# Accessibility audit: WCAG 2.1 AA, 2026-12-13

> **Archived on 20 December 2026.** Manual checks remain tracked in [P3 of the production plan](../production-implementation-plan.md#p3--verify-the-rest-of-the-designer-against-the-designs).

The designer page (`qs-server/src/main/resources/META-INF/resources/`) checked against every WCAG 2.1 level A and AA success criterion. The sign-in page belongs to the identity provider and is not covered.

## How it was checked

- **Measured by browser tests.** An exploratory scan drove the page through its states: the start card, Add Tables, an empty design, a design with a fault, a totals query, the results, the property sheet, the join dialog, the Expression Builder, the Zoom box, the shortcut menus, the field list, the quick guide and the unsaved-changes dialog. In each state it measured the contrast of every piece of text, the names of every control, repeated ids, ARIA references, nested controls and the focus ring at every Tab stop. What it found became checklist items K6–K11, each with a browser test in `KeyboardTest`. Like every checklist item, each runs on SQLite and on PostgreSQL.
- **Read from the code.** The criteria a script cannot measure, such as status messages, timing and keyboard routes, were checked by reading the page.
- **Not checked.** Nothing was tried with a screen reader, speech input or Windows' contrast themes. These are listed at the end.

## What was found and fixed

| Problem | Criterion | Fix | Test |
| --- | --- | --- | --- |
| Muted grey and violet text at 1.7–4.5:1: breadcrumb, badges, hints, inactive tabs, output actions, `kbd` keys, the grid's ‹ › × buttons and placeholders, row and line numbers, SQL comments, data types on cards, dialog text and labels, the NULL marker, empty states | 1.4.3 | Muted text is `#596579` (violet `#6b58a6`), at least 4.6:1 on every background it is drawn on; placeholders `#5f6b80`; the "·" beside a field that is not a key is hidden as decoration | K6 |
| A card's *Remove* button sat inside its header, itself a `role=button` | 4.1.2 | The button is beside the header, placed over it | K7 |
| No focus ring on the two search boxes, the query name or the SQL editor | 2.4.7 | Rings in the accent colour | K8 |
| At 320 px wide (a 1280 px window at 400%) the page was 717 px wide | 1.4.10 | Below 700 px the sidebar, top bar and toolbar wrap above the panels; the canvas, grid and results scroll inside their panels, as content laid out in two dimensions | K9 |
| Text-box and list borders at 1.3–1.6:1, the resize grips at 2.7:1, the grid's focus ring at 1.9:1 | 1.4.11 | Borders `#7d879b`, grips `#727b8e`, rings `#8474ef`, all at 3:1 or more | K10 |
| Messages at the foot of the page went after 4 seconds | 2.2.1 | A message stays until the next key or click, as Access's message boxes stay until answered | K11 |

## Every criterion

"Test" names the checklist item whose browser test covers it. "Read" means it was checked by reading the page's code.

| Criterion | Result | Evidence |
| --- | --- | --- |
| 1.1.1 Non-text content | Pass | Every icon-only button has a name (scan; K7). Icons beside text are decoration. The key icon on a card is inside a field whose name is its table and field |
| 1.2.1–1.2.5 Time-based media | Not applicable | No audio or video |
| 1.3.1 Info and relationships | Pass | Landmarks (sidebar, main, toolbar, sections with names, footer), headings, result tables with `th scope=col`, each grid input named by its row and column ("Criteria for name", "Table of name"), except the Field row's, which are all "Field" with the field as their value. Read |
| 1.3.2 Meaningful sequence | Pass | Source order follows the layout. Read |
| 1.3.3 Sensory characteristics | Pass | Instructions name controls, not shapes or places. Read |
| 1.3.4 Orientation | Pass | Not locked; K9 shows a narrow window works |
| 1.3.5 Identify input purpose | Not applicable | No field asks for the user's own details |
| 1.4.1 Use of colour | Pass | A fault is outlined, underlined with a wavy line, marked `aria-invalid` and described in text; a join in error is dashed. Read |
| 1.4.2 Audio control | Not applicable | |
| 1.4.3 Contrast (minimum) | Pass | K6 in eleven states; K2–K4 for panels, grid lines and cards |
| 1.4.4 Resize text | Pass | At 200% (640 px) the page reflows below 700 px; K9 checks 400% |
| 1.4.5 Images of text | Pass | None |
| 1.4.10 Reflow | Pass | K9 |
| 1.4.11 Non-text contrast | Pass | K10 for text boxes, lists, grips and the grid's ring; K2–K4 for panel borders, grid lines and cards |
| 1.4.12 Text spacing | Not checked | Fixed-height grid cells may clip text with the spacing overrides applied |
| 1.4.13 Content on hover or focus | Pass | Hints are the browser's own titles; the field list and shortcut menus close with Escape (G22, G23) |
| 2.1.1 Keyboard | Pass | Joins by the toolbar's Join dialog (V16), join lines reached by Tab (K8), cards moved and sized by arrow keys, columns resized by arrow keys (G28), menus by Shift+F10 (G22), panes by F6 (K1), grid by F2 and arrows (K5) |
| 2.1.2 No keyboard trap | Pass | Dialogs close with Escape; Tab leaves the grid (K5) |
| 2.1.4 Character key shortcuts | Pass | Single-key commands (Delete, F-keys, arrows) are not letters, numbers or symbols. Read |
| 2.2.1 Timing adjustable | Pass | K11 |
| 2.2.2 Pause, stop, hide | Pass | Nothing moves or updates by itself |
| 2.3.1 Three flashes | Pass | Nothing flashes |
| 2.4.1 Bypass blocks | Pass | Landmarks, and F6 between the panes (K1) |
| 2.4.2 Page titled | Pass | "Query Studio" |
| 2.4.3 Focus order | Pass, partly checked | Tab follows the layout (K8). Where the focus goes when a dialog closes was not checked |
| 2.4.4 Link purpose | Not applicable | No links |
| 2.4.5 Multiple ways | Not applicable | One page |
| 2.4.6 Headings and labels | Pass | Read |
| 2.4.7 Focus visible | Pass | K8 |
| 2.5.1 Pointer gestures | Pass | No gesture needs a path or several fingers; every drag has a keyboard or click route (see 2.1.1) |
| 2.5.2 Pointer cancellation | Pass | Commands run on click, not on pointer down. Read |
| 2.5.3 Label in name | Pass | K7: each control's name contains the words it shows |
| 2.5.4 Motion actuation | Not applicable | |
| 3.1.1 Language of page | Pass | `lang="en"` |
| 3.1.2 Language of parts | Not applicable | |
| 3.2.1 On focus, 3.2.2 On input | Pass | Focus and input change the design and its SQL, never the page or the focus. Read |
| 3.2.3 Consistent navigation, 3.2.4 Consistent identification | Pass | One page |
| 3.3.1 Error identification | Pass | A cell at fault is marked `aria-invalid` with the message as its description; the SQL tab's notice is a `role=alert` |
| 3.3.2 Labels or instructions | Pass | Every input is named (scan) |
| 3.3.3 Error suggestion | Pass | Messages say what to change, for example "Column 'customer_id' is ambiguous" until `Table.field` is given (G9) |
| 3.3.4 Error prevention | Not applicable | No legal or financial data. Unsaved changes are asked about (Q3), and a newer version is never overwritten (Q4) |
| 4.1.1 Parsing | Pass | No repeated ids (scan) |
| 4.1.2 Name, role, value | Pass | Every control named (scan), none nested (K7), states as `aria-pressed`, `aria-selected`, `aria-invalid`, `aria-valuenow` |
| 4.1.3 Status messages | Pass | Messages are `role=status`; the drift and SQL notices are `role=alert` |

## Still to check by hand

1. **A screen reader** (NVDA or JAWS with Chrome): adding tables, filling the grid, finding a cell's fault, and reading the results. The grid is a set of named inputs, not an ARIA grid, so a user hears each cell by its label but not its position in a table.
2. **Windows contrast themes** (`forced-colors`): join lines, card headers and the grid's selection are drawn in fixed colours that a theme may override or hide.
3. **Text spacing (1.4.12)**, with the WCAG spacing bookmarklet: the grid's cells and the card fields have fixed heights.
4. **Focus after a dialog closes** (2.4.3).
5. **A cell's fault for a screen reader:** the message is the cell's `title`. `aria-describedby` pointing at the message would be announced more reliably.
