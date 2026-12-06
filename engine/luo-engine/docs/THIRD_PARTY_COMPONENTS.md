# Third-Party Component Registry

This ledger is mandatory before copying, modifying, vendoring, or linking upstream code.

## Intake rules

- Reading source does not grant permission to copy it.
- Do not copy proprietary source, trademarks, logos, or assets without permission.
- Review exact file/component licenses, not only the repository-level license.
- Pin every imported dependency to an immutable release or commit.
- Preserve copyright and license notices and record local modifications.
- Generate an SBOM for distributable builds.
- Review compatibility before combining permissive, weak-copyleft, and copyleft components.
- Missing or ambiguous license metadata means **blocked**, not assumed permissive.

## Required record

| Field | Required information |
|---|---|
| Component | Exact upstream component |
| Source | Canonical repository URL |
| Revision | Immutable commit or release |
| Imported paths | Exact files/directories |
| SPDX license | Per-file/component identifier |
| Notices | Required copyright and license files |
| Modifications | Patch summary and patch location |
| Integration | Static, dynamic, process boundary, or none |
| Obligations | Source disclosure, notices, relinking, patents, etc. |
| Decision | Accepted / rejected / blocked |
| Review | Reviewer and date |

## Initial research candidates — study only, not approved imports

| Project | Research area | Repository-level license signal | Decision |
|---|---|---|---|
| Chromium | Process model, networking, security | BSD-3-Clause core; third-party licenses vary | Study only; audit each component |
| Gecko / Firefox | DOM, CSS, compatibility, privacy | MPL-2.0 and other component licenses | Study only; audit each component |
| WebKit | Rendering and platform integration | BSD plus separately licensed components | Study only; audit each component |
| Servo | Rust architecture, parallelism, embedding | MPL-2.0 | Study only; audit exact files and dependencies |

No upstream source has been copied into Luo Engine at this stage.
