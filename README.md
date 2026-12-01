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
- The default suite excludes `rate-limit` and `destructive` tags. Bulk invitation deletion must only be enabled on a disposable stack.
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
