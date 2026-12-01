#!/usr/bin/env python3
"""Opt-in host runner for failure/recovery tests on a disposable MSINIT stack."""
import argparse
import fcntl
import json
import os
from pathlib import Path
import signal
import subprocess
import sys
import tempfile
import time
from urllib.error import URLError
from urllib.request import urlopen

ROOT = Path(__file__).resolve().parents[1]
TARGETS = {
    "auth": ("auth-service", "deployment", "auth-service"),
    "email": ("email-service", "deployment", "email-service"),
    "file": ("file-service", "deployment", "file-service"),
    "vault": ("vault-service", "deployment", "vault-service"),
    "storage": ("seaweedfs", "statefulset", "seaweedfs"),
    "control": ("wireguard-control", "deployment", "wireguard"),
    "wireguard": ("wireguard", "deployment", "wireguard"),
}


class Controller:
    def __init__(self, state_path):
        self.path = Path(state_path)
        self.state = json.loads(self.path.read_text())

    def command(self, arguments, input_text=None):
        result = subprocess.run(arguments, input=input_text, text=True, capture_output=True, timeout=180)
        if result.returncode:
            # Do not include command input/output: WireGuard key material may be present.
            raise RuntimeError("Control command failed: " + arguments[0])
        return result.stdout

    def docker(self, *arguments, input_text=None):
        return self.command(["docker", "--context", self.state["docker_context"], *arguments], input_text)

    def kube(self, *arguments, input_text=None):
        return self.command(["kubectl", "--context", self.state["kube_context"], "-n", self.state["namespace"], *arguments], input_text)

    def save(self):
        temporary = self.path.with_suffix(".new")
        temporary.write_text(json.dumps(self.state, indent=2))
        temporary.chmod(0o600)
        temporary.replace(self.path)

    def snapshot(self, component):
        if component not in TARGETS:
            raise ValueError("Unsupported test component")
        if component in self.state["components"]:
            return
        container, kind, name = TARGETS[component]
        if self.state["profile"] == "docker":
            data = json.loads(self.docker("inspect", container))[0]
            if not data["State"]["Running"]:
                raise RuntimeError("Test component must already be running: " + component)
            original = {"running": True}
            if component == "wireguard":
                for sidecar in ["wireguard-control", "vpn-router"]:
                    if not json.loads(self.docker("inspect", sidecar))[0]["State"]["Running"]:
                        raise RuntimeError("WireGuard sidecars must already be running")
        else:
            data = json.loads(self.kube("get", kind, name, "-o", "json"))
            replicas = data["spec"].get("replicas", 1)
            if replicas < 1:
                raise RuntimeError("Test component must already have replicas: " + component)
            original = {"replicas": replicas}
        self.state["components"][component] = original
        self.save()

    def ready(self, component):
        container, kind, name = TARGETS[component]
        if self.state["profile"] == "kind":
            self.kube("rollout", "status", kind + "/" + name, "--timeout=120s")
        else:
            deadline = time.monotonic() + 120
            while time.monotonic() < deadline:
                data = json.loads(self.docker("inspect", container))[0]
                if data["State"]["Running"] and data["State"].get("Health", {}).get("Status", "healthy") == "healthy":
                    break
                time.sleep(1)
            else:
                raise RuntimeError("Timed out waiting for component: " + component)
        if component in ["control", "wireguard"]:
            deadline = time.monotonic() + 60
            while time.monotonic() < deadline:
                try:
                    if component == "wireguard":
                        self.wireguard("peers")
                    probe = ["python3", "-c", "import socket; socket.create_connection(('127.0.0.1', 51821), 2).close()"]
                    if self.state["profile"] == "docker":
                        self.docker("exec", "wireguard-control", *probe)
                    else:
                        self.kube("exec", "deployment/wireguard", "-c", "wireguard-control", "--", *probe)
                    break
                except RuntimeError:
                    time.sleep(1)
            else:
                raise RuntimeError("WireGuard control did not become ready")

    def stop(self, component):
        self.snapshot(component)
        container, kind, name = TARGETS[component]
        if self.state["profile"] == "docker":
            self.docker("stop", "--time", "15", container)
        else:
            resource = json.loads(self.kube("get", kind, name, "-o", "json"))
            labels = resource["spec"]["selector"]["matchLabels"]
            selector = ",".join(key + "=" + value for key, value in sorted(labels.items()))
            pods = json.loads(self.kube("get", "pods", "-l", selector, "-o", "json"))["items"]
            self.kube("scale", kind + "/" + name, "--replicas=0")
            for pod in pods:
                self.kube("wait", "--for=delete", "pod/" + pod["metadata"]["name"], "--timeout=120s")

    def start(self, component):
        if component not in self.state["components"]:
            raise RuntimeError("Component was not interrupted by this runner")
        container, kind, name = TARGETS[component]
        if self.state["profile"] == "docker":
            self.docker("start", container)
            if component == "wireguard":
                self.docker("start", "wireguard-control", "vpn-router")
        else:
            replicas = self.state["components"][component]["replicas"]
            self.kube("scale", kind + "/" + name, "--replicas=" + str(replicas))
        self.ready(component)
        del self.state["components"][component]
        self.save()

    def restart(self, component):
        self.snapshot(component)
        container, kind, name = TARGETS[component]
        if self.state["profile"] == "docker":
            # The VPN sidecars share this network namespace; restart its services together.
            if component == "wireguard":
                self.docker("stop", "wireguard-control", "vpn-router")
            self.docker("restart", container)
            if component == "wireguard":
                self.docker("start", "wireguard-control", "vpn-router")
        else:
            self.kube("rollout", "restart", kind + "/" + name)
        self.ready(component)
        if self.state["profile"] == "docker" and component == "wireguard":
            self.ready("control")
        del self.state["components"][component]
        self.save()

    def restore(self):
        errors = []
        for component in reversed(list(self.state["components"])):
            try:
                self.start(component)
            except Exception as error:
                errors.append(component + ": " + str(error))
        if errors:
            raise RuntimeError("Restoration failed: " + "; ".join(errors))

    def wireguard(self, action, input_text=None):
        arguments = ["wg", "pubkey"] if action == "public-key" else ["wg", "show", "wg0", "peers"]
        if self.state["profile"] == "docker":
            return self.docker("exec", "-i", "wireguard", *arguments, input_text=input_text)
        return self.kube("exec", "-i", "deployment/wireguard", "-c", "wireguard", "--", *arguments, input_text=input_text)


def run(args):
    reports = ROOT / "test-results"
    reports.mkdir(exist_ok=True)
    with (reports / "resilience-run.lock").open("a") as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            raise RuntimeError("Another resilience runner is active")
        return run_suite(args)


def wait_for_health(environment):
    pending = {}
    for service in ["AUTH", "EMAIL", "FILE", "VAULT", "VPN"]:
        if environment.get(service + "SERVICE_INTEGRATION") != "true":
            continue
        base_url = environment.get(service + "_BASE_URL", "").strip()
        if not base_url:
            raise ValueError("Missing health-check URL for " + service)
        pending[service] = base_url.rstrip("/") + "/health"
    deadline = time.monotonic() + 120
    while pending and time.monotonic() < deadline:
        for service, url in list(pending.items()):
            try:
                with urlopen(url, timeout=3) as response:
                    if response.status == 200:
                        del pending[service]
            except (URLError, OSError):
                pass
        if pending:
            time.sleep(1)
    if pending:
        raise RuntimeError("Stack is not healthy; no outage tests started: " + ", ".join(pending))


def run_suite(args):
    if not args.disposable:
        raise ValueError("Use --disposable only with a dedicated test stack")
    if args.profile == "kind" and not args.context.startswith("kind-"):
        raise ValueError("The KIND runner requires a kind-* context")
    args.docker_context = args.docker_context or subprocess.check_output(["docker", "context", "show"], text=True).strip()
    command = ["docker", "--context", args.docker_context, "compose", "--env-file", str(Path(args.env_file).resolve()), "config", "--format", "json"]
    config = subprocess.run(command, cwd=ROOT, capture_output=True, text=True, check=True)
    variables = json.loads(config.stdout)["services"]["test-service"]["environment"]
    # Only the selected resilience class runs. Logger and browser tests are not involved.
    environment = os.environ.copy()
    environment.update({key: str(value) for key, value in variables.items() if value is not None})
    wait_for_health(environment)
    reports = ROOT / "test-results"
    reports.mkdir(exist_ok=True)
    state_directory = Path(tempfile.mkdtemp(prefix="resilience-", dir=reports))
    state_file = state_directory / "state.json"
    state_file.write_text(json.dumps({"profile": args.profile, "docker_context": args.docker_context,
            "kube_context": args.context, "namespace": args.namespace, "components": {}}))
    state_file.chmod(0o600)
    environment["RESILIENCE_STATE_FILE"] = str(state_file)
    environment["RESILIENCE_CONTROL_SCRIPT"] = str(Path(__file__).resolve())
    maven = ["mvn", "test", "-Dgroups=resilience", "-DexcludedGroups=rate-limit,destructive",
             "-Dtest=" + args.test, "-Djunit.jupiter.execution.parallel.enabled=false"]
    process = None
    try:
        process = subprocess.Popen(maven, cwd=ROOT, env=environment, start_new_session=True)
        return process.wait()
    finally:
        if process is not None and process.poll() is None:
            os.killpg(process.pid, signal.SIGTERM)
            try:
                process.wait(timeout=15)
            except subprocess.TimeoutExpired:
                os.killpg(process.pid, signal.SIGKILL)
                process.wait()
        if process is not None:
            try:
                os.killpg(process.pid, signal.SIGKILL)
            except ProcessLookupError:
                pass
        try:
            Controller(state_file).restore()
        except Exception as error:
            raise RuntimeError("Restoration incomplete. Retained journal: " + str(state_file)) from error
        state_file.unlink()
        state_directory.rmdir()


def main():
    if len(sys.argv) > 1 and sys.argv[1] in ["control", "restore"]:
        parser = argparse.ArgumentParser()
        parser.add_argument("mode")
        parser.add_argument("action", nargs="?")
        parser.add_argument("component", nargs="?")
        parser.add_argument("--state", required=True)
        args = parser.parse_args()
        controller = Controller(args.state)
        if args.mode == "restore":
            controller.restore()
        elif args.action in ["stop", "start", "restart"]:
            getattr(controller, args.action)(args.component)
        elif args.action in ["peers", "public-key"]:
            print(controller.wireguard(args.action, sys.stdin.read() if args.action == "public-key" else None).strip())
        else:
            raise ValueError("Unsupported control action")
        return 0
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("profile", choices=["docker", "kind"])
    parser.add_argument("--disposable", action="store_true")
    parser.add_argument("--docker-context")
    parser.add_argument("--context", default="kind-msinit")
    parser.add_argument("--namespace", default="msinit")
    parser.add_argument("--env-file", default=str(ROOT / ".env"))
    parser.add_argument("--test", default="ResilienceTests")
    return run(parser.parse_args())


if __name__ == "__main__":
    def interrupt(signum, frame):
        raise KeyboardInterrupt()
    signal.signal(signal.SIGTERM, interrupt)
    try:
        sys.exit(main())
    except KeyboardInterrupt:
        sys.exit(130)
    except Exception as error:
        print("Resilience runner failed: " + str(error), file=sys.stderr)
        sys.exit(1)
