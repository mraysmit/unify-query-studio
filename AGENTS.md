# Query Studio project guidance

## Maven and Java naming

Use `dev.mars` for the Maven groupId of the parent and all Query Studio modules. Keep Java sources and tests under `dev.mars.querystudio`, with matching directory paths. Use `dev.mars.querystudio.api` for the HTTP layer and `dev.mars.querystudio.server` for the headless server.

Keep query processing in the `catalog`, `compiler`, `design`, `dialects` and `execution` packages under `dev.mars.querystudio.engine` in `qs-engine`. Preserve the dependency directions checked by `EngineArchitectureTest`. Put shared database fixtures in `qs-testkit` and its learning tests under `src/test`. Other modules may depend on `qs-testkit` only in test scope.

## One suite: identical look, feel and usability

Query Studio, Unify and annper are parts of one suite of applications. **Their look, feel and usability must be identical, and all of them follow Unify.** Someone who can use one of them must be able to use the others without learning new controls. This is a firm requirement from the user. Do not propose exceptions to it.

- **Same stack.** Build the UI with the suite's shared stack: React, strict TypeScript, Vite, React Router, Ant Design and its icons, Recharts, RTK Query, Zustand and Zod, at the versions the other products use. Do not leave out or replace a part of it because Query Studio could manage without it or because it looks different from Access.
- **Same theme.** Use Unify's colours, fonts, spacing, icons, corners and focus styles, as its mockup defines them (Unify decision D16). The values are in the [implementation plan](docs/IMPLEMENTATION_PLAN.md#query-studio-adoption). Do not restyle a shared control for this product.
- **Same behaviour.** Navigation, tabs, forms, tables, menus, dialogs, messages, loading, empty and error states, keyboard shortcuts and wording work the same way in every product.
- **Check first.** Before designing or changing a screen, look at how Unify does the same thing, in `../unify/ui-mockup` and `../unify/unify-ui`, and match it. If those two differ, the mockup decides the look. If Unify has nothing comparable, ask the user before inventing a pattern. Both folders are read-only from this project.
- **Access.** The query designer copies how the Access query designer works: the canvas, joins, grid, totals, criteria and views. Build them with the suite's theme and controls. Copying Access is never a reason to depart from Unify's look and feel.
- **Which page.** `/unify.html` is the page for users. The Access-styled page at `/` does not follow Unify, so do not send users to it or copy its styling. Keep it working, and do not remove or merge it unless the user asks.

## Read-only prototype

Treat the original `query-studio.html` and its companion `sample-data.json` at the repository root as read-only visual and functional references. Implement the production designer and its tests in `qs-ui`, `qs-api` and `qs-server`. The maintained Access and Unify themes in `qs-ui` remain active production work.

Do not edit, move, delete, refactor, regenerate or migrate prototype files. Keep formatters, dependency installation, build output and test updates away from them. Use observed behavior to write independent production code and tests. Do not import or package prototype code, assets or fixtures.
