# Living Specifications (`specs/`)

Each capability has one living spec file (for example `specs/orders.md`, `specs/dispatch.md`) maintained when a slice closes via `close-change`.

## Format
```markdown
# <Capability Name>

### REQ-<NNN>-<n>: <Short behavioral requirement>
- **Contract:** `<METHOD> <path>` (references `api/tomato-openapi.yaml`)
- **Rule / Invariant:** <exact invariant or error code>
- **Acceptance:** <observable behavior>
- **Test:** `<TestClass>#<testMethod>`
```

## Rules
- Every `REQ-<NNN>-<n>` links to a real JUnit test method name.
- Never silently delete a requirement — mark superseded requirements clearly with the slice that changed them.
- Keep descriptions concise and grounded in `api/tomato-openapi.yaml` and `docs/domain-model.md`.
