# ADR-0014: Dashboard access and Spring Security independence

Status: accepted (owner decision, 2026-12-07; DEPENDENCY_MANAGEMENT_PROMPT.md)

## Spring Security

- No ReqHelme module depends on Spring Security, directly or transitively. The parent POM's
  enforcer `bannedDependencies` rule fails the build if `org.springframework.security:*`,
  `spring-boot-starter-security` or `spring-boot-security` appear in any module.
- ReqHelme never registers or changes security filters, filter chains, authentication providers,
  authorization rules, CSRF, CORS or session settings. Outgoing authentication (ADR-0012) is
  independent of Spring Security.
- No `reqhelme-spring-security` module for now.
- Incoming user identity is never forwarded downstream automatically.

## Dashboard (Phase 10)

- Off by default. Enabled with `reqhelme.dashboard.enabled: true`; path `reqhelme.dashboard.path`
  (default `/reqhelme`), relative to the servlet context path.
- Served by the application's own server. ReqHelme adds no login, tokens, sessions, cookies or
  access-control settings.
- **Restricting access is the operator's job at the network level** (firewall, ingress rules,
  not routing the path through the reverse proxy). When the dashboard is enabled, ReqHelme logs one
  startup warning saying the diagnostics are reachable by anyone who can reach that path, and the
  README says the same. ReqHelme does not claim the dashboard is local-only.
- Read-only GET endpoints; all data redacted (no credentials, header values only after redaction,
  no bodies). If the path collides with an existing mapping, startup fails.
- Applications that already use Spring Security can protect the path in their own configuration;
  ReqHelme does nothing to it either way.
