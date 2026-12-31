PO Parser is a Kotlin Multiplatform project targeting Desktop (JVM).
The application source is in [jvmMain](./composeApp/src/jvmMain/kotlin).

### Build and Run Desktop (JVM) Application

To build and run the development version of the desktop app, use the run configuration from the run widget
in your IDE’s toolbar or run it directly from the terminal:

- on macOS/Linux
  ```shell
  ./gradlew :composeApp:run
  ```
- on Windows
  ```shell
  .\gradlew.bat :composeApp:run
  ```

---

### AI Assist pilot (off by default)

AI Assist is for a single PDF or XLSX purchase order. It only sends data when
the operator clicks **Send to OpenAI**. The regular parser and export work
offline as before. In Settings, clearing the OpenAI project ID turns AI Assist
off again.

For an authorized pilot, use a dedicated OpenAI API project and provide its
API key to the process as `OPENAI_API_KEY` through the local launch environment.
Restart the app and save the matching `proj_…` ID in **Settings → AI Assist**.
Only the project ID is saved in desktop preferences. A ChatGPT password or
subscription is not used. Do not bundle a key with a release or paste one
into issues, screenshots, or logs. Use an authenticated backend holding the
project key before offering this to a wider client deployment.

Choose **PO number only** to change just that field on a locally parsed
order, or **Whole order** to review an editable draft. Review the resolved
order before applying. Customer and SKU validation, pricing, discounts,
unit conversions, and Sage export are local. Nothing is exported automatically.
The PDF (or visible workbook cell data) and optional hint leave the device;
get permission to send the purchase order before using this feature.

---

### Build Windows installers from GitHub

1. Commit and push the version to `main`. On the Mac, run `./build-mac.sh`
   with Node.js and an authenticated GitHub CLI (`gh auth login`). After a
   successful DMG build, the script creates or reuses the unpublished draft
   for that exact commit and prints its link. It does not upload the DMG or
   push commits. Use `./build-mac.sh --local-only` to skip GitHub entirely.
2. Run **Build Windows Installers** on `main` with the draft option checked
   to attach the EXE and MSI to that draft. Run it before moving `main` to the
   next release commit. If no draft exists, the action can create one.
3. Review the draft and both installers under **Releases**, then publish it
   manually.

Go to **Actions → Build Windows Installers → Run workflow** after the workflow
is on the default branch. It uses the existing Gradle packaging tasks on
Windows x64 with Java 21 and WiX. No macOS installer is built.

- Leave the draft option unchecked to build only. Download the EXE, MSI, and
  `release-notes.md` from the run's **Artifacts** section within seven days.
- The draft option only updates an unpublished draft targeting the built
  commit. It leaves existing notes and attachments in place. The
  `POParserVX.Y.Z` tag is created when the draft is published. If you supply a
  support date to the Windows action, it goes in the artifact notes and in a
  new draft, but does not overwrite notes on an existing draft.

The installer and About box versions must agree. Notes include commit subjects
since the previous reachable `POParserV` tag. The Supported Customers date
defaults to the built commit's date; enter the push date as `YYYY-MM-DD` if
different. Update the [supported layout roster](tools/supported-customers.txt)
when adding layouts. Release notes list roster entries active in the bundled
customer master.

---

Learn more about [Kotlin Multiplatform](https://www.jetbrains.com/help/kotlin-multiplatform-dev/get-started.html)…
