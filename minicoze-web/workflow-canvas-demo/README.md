# Workflow canvas demo harness

This directory is only a local development shell for the shared workflow module
under `minicoze-web/src`.

It is not imported by the main application and does not define the production
route. The main application owns routing and will import the page exports from
`src/pages`.

## Development ports

- Main application: `http://localhost:3000`
- Workflow demo shell: `http://localhost:5174`

The demo uses `WORKFLOW_DEMO_PORT` when an explicit override is needed. Both
Vite configurations enable `strictPort`; a port conflict fails instead of
silently switching to another address.
