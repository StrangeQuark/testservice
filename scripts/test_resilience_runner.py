import argparse
import importlib.util
import json
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import Mock, patch

spec = importlib.util.spec_from_file_location("resilience_tests", Path(__file__).with_name("resilience_tests.py"))
runner = importlib.util.module_from_spec(spec)
spec.loader.exec_module(runner)


class RestorationTests(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.path = Path(self.temporary.name) / "state.json"
        self.state = {"profile": "docker", "docker_context": "test", "kube_context": "kind-test", "namespace": "test", "components": {}}
        self.save()

    def save(self):
        self.path.write_text(json.dumps(self.state))

    def test_unknown_component_never_executes_a_command(self):
        controller = runner.Controller(self.path)
        controller.command = Mock()
        with self.assertRaises(ValueError):
            controller.stop("unrelated-service")
        controller.command.assert_not_called()

    def test_previously_stopped_container_is_not_started(self):
        controller = runner.Controller(self.path)
        controller.docker = Mock(return_value=json.dumps([{"State": {"Running": False}}]))
        with self.assertRaises(RuntimeError):
            controller.stop("email")
        self.assertEqual({}, json.loads(self.path.read_text())["components"])
        self.assertEqual(1, controller.docker.call_count)

    def test_journal_is_written_before_a_failed_stop_and_can_restore(self):
        controller = runner.Controller(self.path)
        def docker(*args):
            if args[0] == "inspect":
                return json.dumps([{"State": {"Running": True}}])
            self.assertIn("email", json.loads(self.path.read_text())["components"])
            raise RuntimeError("stop failed")
        controller.docker = docker
        with self.assertRaises(RuntimeError):
            controller.stop("email")
        recovered = runner.Controller(self.path)
        recovered.docker = Mock()
        recovered.ready = Mock()
        recovered.restore()
        recovered.docker.assert_called_once_with("start", "email-service")
        self.assertEqual({}, json.loads(self.path.read_text())["components"])

    def test_kind_restores_original_replica_count(self):
        self.state["profile"] = "kind"
        self.save()
        controller = runner.Controller(self.path)
        resource = {"spec": {"replicas": 3, "selector": {"matchLabels": {"app": "email-service"}}}}
        def kube(*args):
            if args[:2] == ("get", "deployment"):
                return json.dumps(resource)
            if args[:2] == ("get", "pods"):
                return json.dumps({"items": [{"metadata": {"name": "email-test-pod"}}]})
            return ""
        controller.kube = Mock(side_effect=kube)
        controller.stop("email")
        controller.start("email")
        controller.kube.assert_any_call("scale", "deployment/email-service", "--replicas=0")
        controller.kube.assert_any_call("scale", "deployment/email-service", "--replicas=3")
        controller.kube.assert_any_call("wait", "--for=delete", "pod/email-test-pod", "--timeout=120s")

    def test_failed_recovery_retains_the_journal(self):
        self.state["components"] = {"email": {"running": True}}
        self.save()
        controller = runner.Controller(self.path)
        controller.docker = Mock()
        controller.ready = Mock(side_effect=RuntimeError("not ready"))
        with self.assertRaises(RuntimeError):
            controller.restore()
        self.assertIn("email", json.loads(self.path.read_text())["components"])

    def test_restoration_attempts_remaining_components_after_one_fails(self):
        self.state["components"] = {"email": {"running": True}, "file": {"running": True}}
        self.save()
        controller = runner.Controller(self.path)
        controller.start = Mock(side_effect=[RuntimeError("file unavailable"), None])
        with self.assertRaises(RuntimeError):
            controller.restore()
        self.assertEqual([unittest.mock.call("file"), unittest.mock.call("email")], controller.start.call_args_list)

    def test_wireguard_restoration_starts_main_before_sidecars(self):
        self.state["components"] = {"wireguard": {"running": True}}
        self.save()
        controller = runner.Controller(self.path)
        controller.docker = Mock()
        controller.ready = Mock()
        controller.restore()
        self.assertEqual([unittest.mock.call("start", "wireguard"),
                          unittest.mock.call("start", "wireguard-control", "vpn-router")], controller.docker.call_args_list)
        self.assertEqual({}, json.loads(self.path.read_text())["components"])

    def test_maven_failure_still_restores_services(self):
        args = argparse.Namespace(disposable=True, profile="kind", docker_context="test", context="kind-test", namespace="test", env_file="test.env", test="ResilienceTests")
        config = subprocess.CompletedProcess([], 0, stdout=json.dumps({"services": {"test-service": {"environment": {}}}}))
        process = Mock(pid=99999999)
        process.wait.return_value = 1
        process.poll.return_value = 1
        with patch.object(runner, "ROOT", Path(self.temporary.name)), patch.object(runner.subprocess, "run", return_value=config), patch.object(runner.subprocess, "Popen", return_value=process), patch.object(runner.os, "killpg"), patch.object(runner.Controller, "restore") as restore:
            self.assertEqual(1, runner.run(args))
            restore.assert_called_once()
        self.assertEqual([], list((Path(self.temporary.name) / "test-results").glob("resilience-*/*json")))

    def test_missing_opt_in_prevents_subprocess_execution(self):
        args = argparse.Namespace(disposable=False)
        with patch.object(runner.subprocess, "run") as execute:
            with self.assertRaises(ValueError):
                runner.run_suite(args)
            execute.assert_not_called()

    def test_production_kubernetes_context_is_rejected(self):
        args = argparse.Namespace(disposable=True, profile="kind", context="production")
        with patch.object(runner.subprocess, "run") as execute:
            with self.assertRaises(ValueError):
                runner.run_suite(args)
            execute.assert_not_called()

    def test_unhealthy_stack_never_starts_maven_or_creates_a_journal(self):
        args = argparse.Namespace(disposable=True, profile="docker", docker_context="test", env_file="test.env")
        config = subprocess.CompletedProcess([], 0, stdout=json.dumps({"services": {"test-service": {"environment": {}}}}))
        with patch.object(runner, "ROOT", Path(self.temporary.name)), patch.object(runner.subprocess, "run", return_value=config), patch.object(runner, "wait_for_health", side_effect=RuntimeError("not healthy")), patch.object(runner.subprocess, "Popen") as maven:
            with self.assertRaises(RuntimeError):
                runner.run_suite(args)
            maven.assert_not_called()
        self.assertFalse((Path(self.temporary.name) / "test-results").exists())

    def test_health_check_retries_unavailable_services(self):
        response = Mock(status=200)
        response.__enter__ = Mock(return_value=response)
        response.__exit__ = Mock(return_value=False)
        environment = {"AUTHSERVICE_INTEGRATION": "true", "AUTH_BASE_URL": "http://localhost/api/auth"}
        with patch.object(runner, "urlopen", side_effect=[runner.URLError("not ready"), response]) as health, patch.object(runner.time, "sleep"):
            runner.wait_for_health(environment)
            self.assertEqual(2, health.call_count)
            health.assert_called_with("http://localhost/api/auth/health", timeout=3)

    def test_health_check_times_out_without_interrupting_services(self):
        environment = {"VAULTSERVICE_INTEGRATION": "true", "VAULT_BASE_URL": "http://localhost/api/vault"}
        with patch.object(runner.time, "monotonic", side_effect=[0, 121]), patch.object(runner, "urlopen") as health:
            with self.assertRaisesRegex(RuntimeError, "no outage tests started: VAULT"):
                runner.wait_for_health(environment)
            health.assert_not_called()


if __name__ == "__main__":
    unittest.main()
