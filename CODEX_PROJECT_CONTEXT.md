# PO Parser - Codex Project Context

Last updated: 2026-10-12

## How To Use This File

This document is a handoff between Codex sessions and computers. At the start of
a new task, tell Codex:

> Read `CODEX_PROJECT_CONTEXT.md`, inspect the current repository state, and use
> it as background context. Do not assume the document is newer than the code.

The repository and its tests remain the source of truth. Update this file after
meaningful architectural, workflow, or product changes.

## Project Identity

- Product: PO Parser
- Repository: https://github.com/swartzfeger/poparser
- Local path used on the Mac mini: `/Users/jay/dev/kotlin/poparser`
- Current branch: `main`
- Current version: `1.8.5`
- Code baseline before the current RILAB update: `4392367`
- Technology: Kotlin Multiplatform, Compose Desktop, JVM 21
- Gradle Wrapper: `8.14.4`
- Development machine: macOS
- Production client: Windows only

PO Parser imports customer purchase orders in PDF, XLSX, supported DOC/DOCX, or
supported plain-text TXT format, extracts order
and item data, enriches it with Precision Laboratories master data, estimates
shipping boxes, and exports a Sage-ready CSV.

## Product Workflow

1. The user chooses or drags PDF/XLSX/DOC/TXT purchase orders into the application.
2. `OrderFileParser` routes the file to native PDF extraction/OCR, an Excel parser,
   a supported legacy Word parser, or the shared layout registry for plain text.
3. `PdfFieldParser` chooses the best customer-specific layout strategy.
4. The strategy returns `ParsedPdfFields` and `ParsedPdfItem` values.
5. `OrderEnricher` resolves customer data, SKU descriptions, prices, quantity
   discounts, UOM conversions, and GL accounts.
6. `PackagingPlanner` uses the enriched/export quantity for volume and weight.
7. `SageCsvExporter` writes the final Sage-compatible CSV.

Do not calculate pricing or packaging from the raw PO quantity when
`quantityForExport` has been normalized for UOM. Both must use the same resolved
quantity.

AI Assist is a separately invoked pilot (see README setup). Its button is disabled
unless a project ID is saved and a launch environment API key is available.
It sends only on explicit confirmation and returns an editable extraction draft,
not prices or layouts. PO-number-only review copies an existing order and
changes only the number. Whole-order review validates exact master-list
customers and SKUs before using the existing enrichment and export pipeline.

## Important Source Files

- Application shell and dialogs:
  `composeApp/src/jvmMain/kotlin/com/jay/parser/main.kt`
- Main parser UI:
  `composeApp/src/jvmMain/kotlin/com/jay/parser/ui/MainScreen.kt`
- PDF/XLSX/DOC/TXT routing and OCR selection:
  `composeApp/src/jvmMain/kotlin/com/jay/parser/pdf/OrderFileParser.kt`
- TECHNOS legacy Word table parsing:
  `composeApp/src/jvmMain/kotlin/com/jay/parser/parser/TechnosWordParser.kt`
- Produce Packaging DOCX table parsing:
  `composeApp/src/jvmMain/kotlin/com/jay/parser/parser/ProducePackagingWordParser.kt`
- Native PDF extraction:
  `composeApp/src/jvmMain/kotlin/com/jay/parser/pdf/PdfTextExtractor.kt`
- OCR extraction:
  `composeApp/src/jvmMain/kotlin/com/jay/parser/pdf/OcrPdfTextExtractor.kt`
- Customer parser selection:
  `composeApp/src/jvmMain/kotlin/com/jay/parser/parser/StrategyRegistry.kt`
- Enrichment, UOM, pricing, and discounts:
  `composeApp/src/jvmMain/kotlin/com/jay/parser/parser/OrderEnricher.kt`
- Export models:
  `composeApp/src/jvmMain/kotlin/com/jay/parser/models/ExportModels.kt`
- Sage CSV output:
  `composeApp/src/jvmMain/kotlin/com/jay/parser/export/SageCsvExporter.kt`
- Master-list import and persistence:
  `composeApp/src/jvmMain/kotlin/com/jay/parser/masterdata/`
- Packaging import, persistence, and planning:
  `composeApp/src/jvmMain/kotlin/com/jay/parser/packaging/`
- Bundled data:
  `composeApp/src/jvmMain/resources/data/`
- Desktop packaging configuration:
  `composeApp/build.gradle.kts`

## Parsing Architecture

Customer PDF formats are handled by implementations of `LayoutStrategy`. A
strategy has matching/scoring behavior and parsing behavior. `StrategyRegistry`
selects the highest-scoring matching strategy.

Legacy Word `.doc` support currently exists for TECHNOS purchase orders through
Apache POI HWPF (`poi-scratchpad`). `TechnosWordParser` reads table cells directly,
so visually wrapped SKUs are reconstructed without requiring Microsoft Word or
LibreOffice on the client machine. Other `.doc` layouts remain unsupported until
they receive a dedicated parser.

When changing a customer parser:

- Inspect the actual PDF and extracted/debug text first.
- Keep the fix inside that customer's strategy when possible.
- Avoid broad OCR normalization changes for one noisy PO.
- Add a focused regression test using representative extracted lines.
- Run the full test suite because similar SKUs and PO labels occur across
  customers.

RILAB has three supported input variants: its Excel purchase order, the modern
Odoo PDF, and an older table-style PDF headed `Rilab SPA`. Modern Odoo rows may
repeat the SKU in both ordinary and `H40` brackets, may insert a dash after
`H40`, and may wrap a duplicate SKU onto another line. Prefer the `H40` tag,
deduplicate the logical row, and exclude freight/transport rows. The older table
format uses Spanish decimal separators and sometimes places a row's quantity or
unit price on an adjacent extracted line.

Flinn Scientific POs are image-only scans and enter the parser through OCR. The
`To` and `Ship To` columns are commonly merged into the same extracted lines.
Parse the right-hand Raddant Road street number and the following right-hand
Batavia locality dynamically; current examples use both 770 and 950 N. Raddant
Road. Do not reinstate a fixed 950 address.

Jayhawk Texas also uses a modern QuickBooks-style template with a numbered
\`Product or service / Description / Qty / Rate / Amount\` table and \`PO NO.:\`
label. Its additional strategy reads the SKU from the description, validates
the extension, excludes account/instruction rows, and reads the Ship To column
dynamically. The existing Texas and Wisconsin strategies remain registered.
Texas raw vial quantities still use the existing pack conversion in enrichment.

Fisher Scientific POs are unusually noisy and often require OCR. Fisher parsing
contains special segmentation and PO-number recovery logic. Treat broad OCR or
Fisher changes as high risk and test on Windows as well as macOS.

`PdfTextExtractor` is shared, but some multi-page formats use narrowly
fingerprinted plain-text paths to avoid positioned text from different pages
being interleaved:

- George's and Jayhawk use first-page plain extraction because later pages are
  boilerplate or are not part of the order data.
- Pinetree uses plain extraction across all pages because legitimate item rows
  can continue onto page two. Keep its fingerprint specific to Pinetree.

Recent Pinetree regression rules are important:

- Customer-added `Indigo` text is not part of a SKU.
- Wrapped `CHL-10000-` + `1V-100 Indigo` must resolve exactly to
  `CHL-10000-1V-100`.
- Wrapped `PER-10000-` + `1V-100 Indigo` must resolve exactly to
  `PER-10000-1V-100`.
- Product-code tokens may contain slash, period, or combined separators such as
  `33820-BTB/L` and `33813-.25x6`.
- Zero-quantity notes rows are not order items.

OCR currently invokes an external Tesseract executable. On Windows it searches
the app/working directory and standard Tesseract installation paths. On macOS it
searches common Homebrew/MacPorts paths. Do not assume macOS OCR output exactly
matches Windows output.

Precision Laboratories web invoices for `TSAPER100` can be billed to DSA
Detection as well as TSA. The shared invoice strategy checks DSA billing
identity before trying a TSA location and reads DSA's Ship To column using PDF
coordinates. Ordinary TSA invoices continue to use their billing location to
resolve the Sage account.

## Current Layout Coverage

`StrategyRegistry` currently registers 126 customer layout strategies. Inspect
the registry rather than relying on an old customer list in a chat transcript.

Notable layouts added or substantially revised since the original August 4
context include Beta Procesos, Butler Chemical, Advance Products, Aldon/Gateway,
C&M Representaciones, Devere, National Chemicals, Ramco XLSX, Apothecary
Products, Cambridge Environmental, Franz Ziel, Gasco Industrial, McCoy Health
Science, Rideau Group, St Marks Powder, Summit Supply, Technos DOC, Uni-Kem,
Curis System, Daigger, George's, Laboratory Sales, United Scientific, Micro
Essential Laboratory, VWR, Jayhawk, Ecolab/Nalco, and Pinetree.

Chem Mark purchase orders use a dedicated XLSX parser. The parser selects
`CHEM MARK OF EAST TE` or `CHEM MARK of SAN ANT` from the ship-to company name;
it must not infer the account from the workbook heading alone.

Summit Supply's XLSX parser supports both its original `QTY / ITEM #` template
and the newer `Supply Source Item # / Price - each / qty/case` template.
The newer workbook carries its name only in a logo, so matching combines its
Brentwood address with the distinctive table and PO labels (or a textual Summit
Supply identity). Worksheet names and PO/header row numbers are not fixed for
that format. Read the address from the workbook, keep ordered case quantities
unchanged, and normalize the observed `QAC-400-IV-50` typo to `QAC-400-1V-50`.

Colorado Early Education Network uses a clean Word-generated PDF with adjacent
bill-to and ship-to columns. Its positioned strategy reads the right-hand ship-to
column dynamically and joins wrapped item numbers such as
`CHL-10000-1V-` + `100` without invoking fuzzy SKU correction.

Later additions include Produce Packaging DOCX, Hagnos Hygiene, Science Takeout,
Cardigan, and LD Carlson. Version 1.8.0 also includes targeted fixes for ECA
Educational Services, TCD Parts, TSA locations, Electronic Controls Design,
Bartovation discount identifiers, School Specialty pricing, MirOil, Fisher's
clean non-OCR format, and VWR.

Hagnos Hygiene uses a clean Excel-generated PDF whose extracted bill-to and
ship-to columns collapse onto shared text rows. Its dedicated strategy separates
the repeated Taiwanese address, retains the ship-to contact, and parses the
`US$` item rows with extension validation.

Science Takeout uses a clean PDF with shipping and billing addresses extracted
side by side. Its dedicated strategy selects the left-hand shipping address,
uses the `@sciencetakeout.com` identity as a narrow fingerprint, and validates
each item row against its extended amount.

Ecolab and Nalco ship-to parsing must remain dynamic. Known addresses may help
normalization, but new addresses and small variations such as a different door
must still be parsed from the PO rather than forced to a single hard-coded value.

Chosun Measurement POs do not carry dedicated PO numbers. Its strategy derives
one from the document date using `CHO` + `MMddyy`; for example, September 10,
2026 becomes `CHO091026`. Chosun's `LABELS <product>` notation maps to the
existing `PLBL` master SKU, and quantities such as four packages of
`145-500V-100` remain four rather than being divided by the vial count.

Covenant Aviation Security POs are image-only, low-contrast scans. A narrowly
fingerprinted grayscale PSM 4 OCR pass preserves their boxed date and item table.
The printed `CAS-549650 WJR` value is not used as the exported PO number; the
strategy derives `COV` + `MMddyy` from the document date, such as `COV091026`.
OCR may confuse boxed date slashes with `7`, so date recovery validates the
result against real calendar dates. If OCR drops the boxed date entirely, the
scanner PDF's creation date is used as a Covenant-only fallback. Covenant's
`TSAPER100` quantity is recovered from extension divided by unit price and
checked against master pricing.

## Enrichment And UOM Rules

`OrderEnricher` is the central authority for resolved customer data, SKU repair,
master pricing, quantity discounts, UOM normalization, GL accounts, and the call
to packaging.

The raw PO price is retained as `unitPriceReference`, but normal exported pricing
comes from the active master data and customer price level. `PLBL` is a special
fallback that may use the parsed PO price when no master price exists.

UOM handling is customer-sensitive. The presence of `144V`, `500V`, `1V`, `1B`,
or similar text in a SKU does not mean every customer's visible quantity should
always be divided. Existing exceptions in `OrderEnricher` are intentional.

Regression examples:

- Intercon `145-144V-100`, raw quantity 288, resolves to quantity 2.
- School Specialty 12-vial quantities are divided into sellable packs.
- Jayhawk WI keeps order quantity and adjusts mapped price instead.
- Some Diversified, Dove, and Eisco rows already express pack quantity and must
  not be divided a second time.
- Auto-Chlor has special vial/strip quantity and price behavior.
- Apothecary Products orders individual vials, so visible `EA` quantities are
  divided by the vial-pack segment in the SKU (`12V`, `144V`, and so on).
- Butler Chemical orders `145-500V-100` as individual vials, so its visible
  quantity is divided by 500 into sellable packages.
- Beta Procesos `1V` quantities already represent the ordered sellable quantity
  and remain unchanged.
- Eisco's `SPC-GEN-2V` is priced per complete two-vial genetics kit. Its ordered
  EA quantity is already kits and must not be halved because of the `2V` suffix.

When fixing UOM behavior, verify all of these independently:

- `quantityRaw`
- `quantityForExport`
- `unitPriceResolved`
- extended CSV amount
- packaging volume, weight, and box count

## Master Data

Bundled defaults live in:

- `data/items.json`
- `data/customers.json`
- `data/glAccounts.json`
- built-in quantity-discount defaults from `QtyDiscountMapper`

The UI's **Update Master List** dialog imports a client XLSX file and writes JSON
overrides outside the installed application. Imported overrides take precedence
over bundled resources. Existing imports are backed up before replacement.

The Item Master List's `Qty Discount ID` column is retained in `ItemCatalog`.
`QtyDiscountMapper` uses that per-SKU ID to connect actual items to grouped
rules on the Qty Discounts sheet. This is required for aliases such as
Bartovation quires, `PAA-1000-1V-50`, and the SPC chlorine SKUs. Older imported
item JSON files that predate this field inherit the bundled ID mappings.

Prices support three decimal places. JSON numbers omit unnecessary trailing
zeroes, so `265.250` may be represented as `265.25` without losing value.

The bundled defaults were most recently refreshed from **Master List
12.04.26.xlsx**. The bundle contains 303 active customers, 634 item descriptions,
499 priced items, 659 GL-account mappings, 70 quantity-discount IDs, and 62
quantity-discount rules. Compared with 11.16.26, the master reactivates
`IMPACT WATER`. Items, GL mappings, discounts, and the source dimensions
sheet were unchanged. Existing customer
layout strategies remain in the codebase so a later master-list refresh can
reactivate those customers.
When a retained layout recognizes a customer that is absent from the active
customer master, `OrderEnricher` throws `InactiveCustomerException` before any
order can be exported. The main UI blocks that order and tells the user to
onboard the customer again in Sage. Other active orders in the same batch may
continue parsing.

Bartovation's `QAC-1500-1V-50` 500-unit discount tier is an explicit fixed
price of `$3.75` through quantity 4,999. The 250-unit percentage tier and the
5,000-unit 9% tier retain their normal calculations.

Aldon/Gateway PDFs are image-only two-column forms. Their OCR path uses an
exact-customer grayscale PSM 4 pass so the PO header and item rows remain
together. Aldon PO recovery accepts six-digit `2xxxxx` numbers and the observed
OCR variants of the `Vnd#` SKU label; unrelated OCR layouts retain their existing
processing.

The bundled revision is declared in `data/masterDataRevision.json`. On startup,
`MasterDataStore` compares that revision with any persisted user import. An older
import is backed up and retired automatically so a newly shipped bundled master
list takes effect without requiring **Restore Defaults**. An imported list with
the same or a newer revision remains active. Legacy metadata derives its revision
from the source filename, falling back to its import date when necessary.

Application data locations:

- macOS: `~/Library/Application Support/PO Parser/`
- Windows: `%APPDATA%\PO Parser\`

Master overrides are under `master-data/`. Packaging overrides are under
`packaging-data/`.

## Packaging Calculator

Packaging support was introduced in version 1.6.0 and is preliminary.

- Product dimensions and weights come from `productPackaging.json`.
- Missing exact dimensions may fall back to bundled SKU-suffix defaults from
  `packagingSuffixDefaults.json`; exact product weights remain authoritative.
- The bundled dataset contains 184 products: all 184 have weights and 183 have
  complete dimensions.
- The user can replace the data through **Update Packaging Data** using a CSV.
- Missing measurements do not block order parsing; they produce a review status.
- Box capacity reserves 10 percent for packing material (`MAX_FILL_RATIO = 0.90`).
- Maximum weight is 50 pounds per box.
- Box IDs 1 through 15 and dimensions are defined in `ShippingBoxes.kt`.
- Box 15 is pallet-sized and is reserved for Ecolab, Dove Material, and Krowne;
  other customers use Box 1 as their largest eligible box.
- Packaging calculations use `quantityForExport`, not `quantityRaw`.
- The UI shows total boxes and box plan in the parsed-order summary.
- The CSV writes the shipping plan to `Invoice Note`; packaging measurements stay in the UI.
- Invoice notes identify grouped box count, per-box weight (or `?`), box ID and
  dimensions, and the one-based order line numbers contained in each box.
- SKU segments `12V`, `24V`, `400V`, and `500V` represent indivisible packages;
  packaging calculations round fractional resolved quantities up to a whole package.

The current planner is volume-based with per-item dimensional fit checks. It is
not a full three-dimensional spatial packing engine. The product measurement
database is incomplete by design and will be improved over time.

## Sage CSV Requirements

The exporter intentionally produces:

- Windows-1252 encoding
- CRLF line endings
- quoted CSV cells
- negative unit prices and amounts for Sage import
- exactly three decimal places for unit prices
- an `Invoice Note` shipping summary on only the first line of an order

The **Round Up to Nearest Cent** setting defaults on. It rounds a three-decimal
unit price ending in 5 to two decimals before calculating the exported amount;
turning it off preserves the three-decimal master price.

Quantity-discount prices follow Sage's separate calculation path: calculate the
discount with `BigDecimal`, round the result to four decimal places, and then
round the final discounted unit price to two decimals. This prevents an exact
result such as `3.7345` from being prematurely rounded to `3.735` and then to
`3.74`. Undiscounted master prices retain their original three-decimal behavior.

The **No Ship Via**, **No Ship To**, and **No Box Weights and Dimensions Needed**
settings can blank those fields or the packaging Invoice Note during export. The
parsed-order UI retains detailed volume, weight, box-plan, and packaging-status
information that is no longer exported as separate CSV columns. Preserve Sage
column ordering unless the client explicitly approves a schema change.

## Build And Test

Use JDK 21.

The repository pins Gradle 8.14.4 in
`gradle/wrapper/gradle-wrapper.properties`. Always use `./gradlew` or
`gradlew.bat`; a separately installed Gradle version should not control builds.

Run the app on macOS:

```bash
./gradlew :composeApp:run
```

Run all checks:

```bash
./gradlew :composeApp:check
```

Create the native distribution for the current host:

```bash
./gradlew :composeApp:createDistributable
```

Windows development run:

```powershell
.\gradlew.bat :composeApp:run
```

Windows MSI/EXE build:

```powershell
powershell -ExecutionPolicy Bypass -File .\build-windows.ps1
```

`build-windows.ps1` invokes `gradlew.bat`, so it uses the repository's wrapper.
It currently sets `JAVA_HOME` to `C:\Program Files\Java\jdk-21.0.10`; adjust that
path only when the Windows JDK installation differs.

Compose native installers must be built on their target operating system. A
successful macOS package does not prove that Windows packaging succeeds.

Before finishing a change, normally run:

```bash
./gradlew :composeApp:check
git diff --check
git status --short
```

Check `git status` for untracked files before committing. Version 1.6.0 initially
failed to compile on Windows because tracked code referenced new packaging files
that had not been added to Git.

## Releases

The manual **Build Windows Installers** workflow runs the existing EXE/MSI
packaging tasks on GitHub's Windows x64 runner. It uploads both installers
and generated notes as build artifacts. After a successful Mac build,
`./build-mac.sh` can create the unpublished draft for the committed and pushed
`main` revision (use `--local-only` to skip GitHub). The workflow's optional
draft job attaches installers to that draft if it targets the same commit,
or creates one if none exists. Publishing is manual. See the README for setup.

GitHub Releases are used to distribute the application:

https://github.com/swartzfeger/poparser/releases

The Windows installer uses a stable `upgradeUuid` in `composeApp/build.gradle.kts`.
Do not change it for future releases of the same Windows application.

The application version currently appears in both:

- `APP_VERSION` in `main.kt`
- `appVersion` in `composeApp/build.gradle.kts`

Update both together. A future improvement should establish one version source.

## Codex And Computer Handoff

Codex task history should not be treated as synchronized across accounts or
computers. For a handoff:

1. Commit and push intended source, data, tests, and this context file.
2. Confirm `git status --short` is clean, or explicitly document every remaining
   local-only file.
3. Clone or pull `main` on the destination computer and ask Codex to read this
   file, inspect the repository state, and treat code/tests as newer evidence.
4. Reattach representative PDFs, XLSX files, debug logs, and CSV exports when a
   parsing task depends on them. Desktop samples are not stored in this repo.
5. Copy runtime overrides separately when needed. Files under macOS
   `~/Library/Application Support/PO Parser/` or Windows `%APPDATA%\PO Parser\`
   are local application data and do not travel through Git.

At this update, the working tree contains five untracked regression-test files:

- `EcolabLayoutStrategyTest.kt`
- `JayhawkSalesLayoutStrategyTest.kt`
- `MicroEssentialLaboratoryLayoutStrategyTest.kt`
- `PinetreeInstrumentsLayoutStrategyTest.kt`
- `VwrLayoutStrategyTest.kt`

These files will not reach another account or computer through Git until they
are intentionally added and committed.

## Discussed But Not Implemented

A lightweight update checker is desired in the About dialog. This is explicitly
not a silent/self-installing updater.

Proposed behavior:

1. **Check for Updates** queries the latest public GitHub Release.
2. It compares the release version with the installed application version.
3. If newer, it shows the new version and an **Open Download Page** action.
4. The action opens the exact GitHub Release page in the default browser.
5. **View Changelog** opens the repository's Releases page.

The repository is public, so the application should not embed a GitHub token.
Release tag formats have historically included names such as
`POParserV1.6.0`; version parsing should extract semantic version numbers rather
than require a tag to start with only `v`.

## Current Regression Tests

Focused tests currently cover:

- master-list import
- quantity discounts
- Sage CSV formatting and packaging columns
- packaging CSV import and box planning
- Auto-Chlor
- Apothecary Products
- Bartovation
- Beta Procesos
- Butler Chemical Products
- Cambridge Environmental
- Chosun Measurement
- Colorado Early Education Network
- Covenant Aviation Security
- Electronic Controls Design
- Eisco
- Fisher Scientific
- Franz Ziel GmbH
- Gasco Industrial
- Intercon Chemical
- McCoy Health Science
- Rideau Group
- School Specialty
- Sanitech
- Summit Supply
- Technos
- UNI-KEM.COM

When a real customer PO reveals a bug, prefer adding a small extracted-text test
to the corresponding strategy test rather than committing confidential source
documents to the repository.

## Collaboration Guardrails

- Read the code and current Git status before editing.
- Do not revert unrelated user changes in a dirty worktree.
- Keep customer-specific parsing fixes narrowly scoped.
- Preserve cross-platform behavior; the client runs Windows even though most
  development happens on macOS.
- Validate output CSV contents, not only whether parsing completed.
- Be conservative with Fisher/OCR changes because previous broad OCR experiments
  improved one field while damaging the rest of the order.
- Do not commit client purchase orders, exports, master lists, or debug logs
  unless the user explicitly requests it and confidentiality has been considered.
- Add every new source/resource/test file to Git before publishing a release.

## Maintaining This Handoff

Update this document when any of the following changes:

- application version or release process
- parsing/enrichment architecture
- persisted data format or location
- UOM rules with broad impact
- Sage CSV schema
- packaging algorithm or box catalog
- OCR installation/distribution strategy
- update-checking behavior

Do not turn this into a chronological chat log. Keep durable decisions here and
put detailed behavior in code and tests.
