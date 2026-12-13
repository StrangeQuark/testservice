# Testservice
**Testservice** is an end-to-end testing solution for all the services in the MSINIT stack.
<br><br><br>

## Features
- Full API testing coverage for all services within MSINIT
- UI testing for the Reactservice
- Ready-to-run Docker environment
- Jenkins configuration for running tests remotely
  <br><br><br>

## Technology Stack
- Java 17+
- Docker & Docker Compose
- Jenkins
- Playwright
- JUnit 5
  <br><br><br>

## Getting Started

### Prerequisites
- Docker and Docker Compose installed
- Java 17+ (for development or test execution outside Docker)
  <br><br>

### Running the Application
Clone the repository and start the service using Docker Compose:

```
git clone https://github.com/StrangeQuark/testservice.git
cd testservice
docker-compose up --build
```
<br>

### Environment Variables
The `.env` file is required to provide necessary configuration with Authservice. Default values are provided in `.env` file so the application can run out-of-the-box for testing.

⚠️ **Warning**: Do not deploy this application to production without properly changing your environment variables. The provided `.env` is not safe to use past local deployments!
<br><br>

## Deployment
This project includes a `Jenkinsfile` for use in CI/CD pipelines. Jenkins must be configured with:

- Docker support
- Secrets or environment variables for configuration
- Access to any relevant private repositories, if needed
  <br><br>

## Optional: MSINIT Integration
This service is meant to be used in conjunction with the other services within the MSINIT stack.

It is fully compatible with each service, and is meant to be initialized via the MSINIT.com webpage
<br><br>

## License
This project is licensed under the Apache License 2.0. See `LICENSE` for details.
<br><br>

## Contributing
Contributions are welcome! Feel free to open issues or submit pull requests.

## Phase-one E2E coverage

Run against a dedicated, disposable test stack. The tests create and delete data.
Keep the application integrations aligned with TestService's existing integration flags.
Use AuthService and GatewayService's `.env.test` files when starting the secured test stack.
Repeated suites share Auth's Redis rate-limit counters; use a fresh test stack or let the windows expire between runs.

- Secured API and UI tests no longer require EmailService unless the operation actually uses email.
- With Auth disabled, selected File, Vault, Email, and Telemetry integrations run standalone round-trip tests.
- React's basic page and header tests run without Auth.
- Enabled integrations must be reachable; disabled integrations are skipped, not reported as successful tests.
- The configuration test reports explicitly when no integrations are selected.
- Auth, file, vault, and template helpers clean up resources they created. Append-only telemetry events and delivered test emails remain in the disposable stack.
- Helpers do not read Auth credentials when Auth is disabled.
- The default suite excludes `rate-limit`, `destructive`, and `resilience` tags. Bulk invitation deletion must only be enabled on a disposable stack.
- Local Maven runs must export integration flags: JUnit environment-variable conditions do not read dotenv files.

The ordinary suite uses the existing Docker workflow. To propagate test failures to a caller:

```sh
docker compose up --build --abort-on-container-exit --exit-code-from test-service
```

Reports remain in `test-results/report.html`. No deployment or production-service changes are required.

## Phase-two plan

1. Expand Auth coverage for invitation misuse, session isolation, and password changes.
2. Exercise File and Vault access boundaries, membership removal, and ownership invariants with separate users.
3. Verify binary downloads, ZIP entries and contents, and exact streaming ranges.
4. Verify the same file workflow through Gateway, including authorization and response contents.

Phase-two coverage is tagged `phase-two`:

- `AuthSecurityTests`: invalid, mismatched, deleted, and consumed invitations; independent user sessions; refresh-token replay after logout; rejected and successful password changes.
- `FileAccessTests`: collection ownership, membership removal, and read/write boundaries.
- `VaultAccessTests`: the existing OWNER, MANAGER, and MAINTAINER roles, ownership invariants, revoked membership, and secret isolation.
- `FileContentTests`: binary and zero-byte downloads, exact ZIP entries and contents, cross-chunk byte ranges, streamed-file reconstruction, and deletion.
- `GatewayFileTests`: the same content checks through Gateway, plus authentication and permission propagation.

Each group creates unique resources and cleans them up. File content tests can run without Auth; the security-specific cases require it. Gateway cases require Gateway and File integrations. Vault cases require Vault and Auth integrations.

Run the phase-two group against a running, disposable stack with integration flags exported:

```sh
mvn test -Dgroups=phase-two
```

The ordinary suite includes these tests. If a failure requires a downstream-service change, stop for review without changing that service or weakening the assertion.

## Phase-three coverage

The default suite includes tests tagged `phase-three`. Run only this group with
`mvn test -Dgroups=phase-three` and integration flags exported.

- VPN API lifecycle tests run with or without Auth; access-control tests require Auth.
- React VPN tests require React and VPN; administration tests additionally require Auth.
- QR codes are decoded and compared to the exact configuration. Private keys and configurations are not included in assertion messages or saved to test-results.
- Each test revokes only its own devices before deleting its test users. Existing devices and users are preserved.
- Logger tests require Logger and Auth, plus an accessible OpenSearch endpoint. The cross-service trace test additionally requires Gateway and Telemetry.
- A fresh trace ID is used for each test. Searches poll for up to 30 seconds for asynchronous ingestion; existing logs are not deleted.
- These tests validate VPN API/configuration behavior, not real WireGuard tunnel traffic.

Configure OPENSEARCH_USERNAME and OPENSEARCH_PASSWORD with credentials accepted by the deployed OpenSearch instance. Local self-signed OpenSearch HTTPS is accepted only by the test search client.

OpenSearch remains internal. For KIND, establish a temporary local tunnel before the suite:

```sh
kubectl --context kind-msinit -n msinit port-forward service/opensearch 19200:9200
```

With Docker Desktop, the TestService container reaches a host-side `kubectl port-forward`
through `host.docker.internal`, rather than its VM loopback. Override only the test endpoint:

```sh
OPENSEARCH_BASE_URL=https://host.docker.internal:19200 docker compose run --rm test-service
```

For Docker, use a temporary forwarding container on Logger's network (check the actual network name with `docker network ls`):

```sh
docker create --name opensearch-test-forwarder --network shared-network \
  -p 127.0.0.1:19200:19200 alpine/socat \
  TCP-LISTEN:19200,fork,reuseaddr TCP:opensearch:9200
docker network connect loggerservice_logger-network opensearch-test-forwarder
docker start -a opensearch-test-forwarder
```

Set LOGGERSERVICE_INTEGRATION=false when Logger is absent; its tests are skipped.
When enabled, missing connectivity or incorrect credentials fail the tests.
New settings must also be added to the local or CI-supplied TestService .env.
Generated-stack OpenSearch test credentials are not automatically synchronized by this TestService-only change; configure them from Logger's environment.

After testing, remove the temporary Docker forwarder with `docker rm -f opensearch-test-forwarder`.

## Phase-four resilience tests

Resilience tests deliberately interrupt services. They are tagged `resilience` and
excluded from the default suite. Existing integration flags gate each scenario.
Use a healthy, dedicated disposable stack with matching TestService settings;
AuthService and GatewayService should use their `.env.test` files.

Run the host-side runner from TestService (Python 3, Maven, and Java 21 required):

```sh
python3 scripts/resilience_tests.py docker --disposable
python3 scripts/resilience_tests.py kind --disposable --context kind-msinit --namespace msinit
```

The runner uses the current Docker context unless `--docker-context` is supplied.
It reads TestService's `.env` through Docker Compose; use `--env-file /path/to/test.env`
for another configuration. It does not launch stacks or change their environment files.
Before Maven starts, it waits up to two minutes for the enabled Auth, Email, File,
Vault, and VPN health endpoints. An unhealthy stack aborts before any interruption.
Kubernetes execution is restricted to KIND contexts. The control tools and credentials
stay on the host; no Docker socket or kubeconfig is added to the test container.

For an individual scenario:

```sh
python3 scripts/resilience_tests.py kind --disposable \
  --test 'ResilienceTests#registrationCanRetryAfterEmailOutageTest'
```

Coverage includes required Email failure/registration retry, File/Vault cleanup
failure/user-deletion retry, WireGuard-control failure/device-state preservation,
file-byte persistence across FileService and SeaweedFS restarts, Vault-variable
persistence, refresh-token revocation across Auth restart, and actual WireGuard peer
presence across interface restart/revocation. These are control-plane checks, not
an end-to-end VPN traffic/handshake test. SeaweedFS restart checks require the bundled
SeaweedFS deployment; they are not intended for a stack using an external S3 bucket.

Tests run sequentially; a JUnit guard skips remaining scenarios after the first
test or cleanup failure. The runner records original
container state or replica counts before each interruption. Test `finally` blocks,
JUnit cleanup, and runner cleanup restore interrupted components. The runner never
removes database/storage volumes or Kubernetes PVCs. Docker WireGuard restarts also
restart its shared-network-namespace sidecars; KIND restarts replace its WireGuard pod.
Do not run this suite concurrently with other test suites or deployments.

If restoration fails or the runner is forcibly killed, its state journal remains
under `test-results/resilience-*/state.json`. Restore with:

```sh
python3 scripts/resilience_tests.py restore --state /absolute/path/to/state.json
```

The runner exits nonzero for test failures or unsuccessful restoration. It preserves
a failed-restoration journal for manual recovery. Review failures requiring downstream
changes before modifying another service. Runtime test fixtures are deleted only after
interrupted dependencies have been restored.

Verify the runner's restoration behavior without touching Docker or Kubernetes:

```sh
python3 -m unittest discover -s scripts -p 'test_resilience_runner.py'
```

## Responsive React layouts

`ReactResponsiveTests` runs with the default suite and is tagged `responsive`.
It checks 320px and 390px phones, a 640px intermediate width, a 768px tablet,
844px landscape, and 1440px desktop in both themes using WebKit. It covers navigation,
authentication, Files, membership dialogs, Settings, Vault, administration, VPN
configuration, and media viewers. Checks include horizontal overflow, overlapping
navigation, dialog bounds, and controls clipped by scrolling containers.

These layout tests intercept browser API requests with sample data, including long
names and a large image; they never create real users, files, secrets, or VPN devices.
The other E2E tests continue to exercise the real APIs. Existing integration flags
skip layouts for absent services. Start React with matching integration settings.

Run only the layout tests against the running UI:

```sh
docker compose build test-service
docker compose run --rm test-service -Dtest=ReactResponsiveTests
```

A short 360px by 400px viewport additionally checks form scrolling. Physical phone
keyboards, safe areas, and native pickers still need manual testing on real devices.
