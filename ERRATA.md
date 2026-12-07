# ERRATA.md — Known Oddities and Workarounds

This file documents deviations, inconsistencies, and workarounds we've encountered—particularly in upstream dependencies or specifications. Each entry explains what we found, why it matters, and how we handle it.

---

## E001: Inconsistent JSON Formatting in Cucumber Compliance Files

**Date discovered**: 2025-12-28

**Source**: `cucumber/gherkin` testdata (compliance suite)

**Description**:
The official Cucumber compliance test files (`.ast.ndjson`, `.pickles.ndjson`) have inconsistent JSON formatting:

- Some files use compact format (no spaces after separators):
  ```json
  {"gherkinDocument":{"comments":[],"feature":{...}}}
  ```

- Some files use spaced format (space after `:` and `,`):
  ```json
  {"gherkinDocument": {"comments": [], "feature": {...}}}
  ```

Examples:
- `background.feature.ast.ndjson` → compact
- `conjunctions.feature.ast.ndjson` → spaced
- `descriptions.feature.ast.ndjson` → compact

**Impact**:
Byte-for-byte string comparison fails even when JSON is semantically identical.

**Our workaround**:
We compare AST and pickle output using parsed JSON equality (`json/parse-string`) instead of string equality. This is semantically correct but means we're not doing strict byte-for-byte compliance.

**Upstream status**: Not reported. This appears to be an artifact of different tool versions generating the expected files at different times.

---

## E002: ~~Canonical Formatter Does Not Support Rule: Blocks~~ (RESOLVED)

**Date discovered**: 2025-12-29
**Date resolved**: 2026-01-01

**Source**: ShiftLefter canonical formatter (`shiftlefter.gherkin.printer/canonical`)

**Resolution**:
Canonical formatting now fully supports `Rule:` blocks. All 46 Cucumber compliance files (including those with Rules) format correctly.

**Original issue (historical)**:
The canonical formatter previously returned an error for files containing `Rule:` blocks. This was a temporary limitation during development, now lifted.

---

## E003: Canonical Formatter Normalizes Line Endings to LF

**Date discovered**: 2025-12-29

**Source**: ShiftLefter canonical formatter (`shiftlefter.gherkin.printer/canonical`)

**Description**:
The canonical formatter normalizes all line endings to LF (`\n`), regardless of the original file's line endings. This means:
- CRLF (`\r\n`) → LF (`\n`)
- CR (`\r`) → LF (`\n`)
- Mixed line endings → all LF (`\n`)

This is intentional behavior for deterministic output.

**Impact**:
After canonical formatting, a file's line endings will all be LF. This may cause diff noise when formatting files with CRLF line endings (common on Windows).

**Our workaround**:
For byte-perfect roundtrip that preserves original line endings, use the lossless functions instead:
- `print-tokens` — preserves exact line endings from the original file
- `roundtrip` / `roundtrip-ok?` — string-based lossless roundtrip

The lexer (`lex`) preserves all line ending types (LF, CRLF, CR, mixed) in token `:raw` fields.

**Upstream status**: By design. Canonical formatting is meant to produce deterministic output; LF is the standard Unix line ending.

---

## E004: Canonical Formatter Normalizes Tag Spacing

**Date discovered**: 2025-12-29

**Source**: ShiftLefter canonical formatter (`shiftlefter.gherkin.printer/canonical`)

**Description**:
The canonical formatter normalizes tag spacing to a single space between tags, regardless of the original spacing. This means:
- Multiple spaces: `@smoke   @slow` → `@smoke @slow`
- Tabs: `@smoke\t@slow` → `@smoke @slow`
- Joined tags: `@tag1@tag2` → `@tag1 @tag2`

This is intentional behavior for deterministic output.

**Impact**:
After canonical formatting, unusual tag spacing will be normalized. This is generally desirable for consistency but means the canonical output won't match the original byte-for-byte if the original had unusual spacing.

**Our workaround**:
For byte-perfect roundtrip that preserves original tag spacing, use the lossless functions instead:
- `print-tokens` — preserves exact spacing from the original file
- `roundtrip` / `roundtrip-ok?` — string-based lossless roundtrip

The lexer preserves all original spacing in token `:raw` fields.

**Upstream status**: By design. Canonical formatting is meant to produce normalized, consistent output.

---

## E005: Encoding Header (`# encoding:`) Is Ignored

**Date discovered**: 2025-12-30

**Source**: ShiftLefter parser (`shiftlefter.gherkin.lexer`)

**Description**:
The Gherkin specification allows an optional `# encoding: <charset>` comment at the start of a file to declare the file's character encoding. ShiftLefter currently ignores this header and always assumes UTF-8.

```gherkin
# encoding: iso-8859-1
Feature: This file claims to be ISO-8859-1
```

The parser will:
1. Parse the line as a regular comment
2. Continue assuming UTF-8 encoding
3. Fail with `:io/utf8-decode-failed` if the file contains non-UTF-8 bytes

**Impact**:
Files that declare a non-UTF-8 encoding and contain bytes invalid in UTF-8 will fail to parse. This is rare in practice since most Gherkin files are UTF-8.

**Our workaround**:
Convert files to UTF-8 before processing. Most editors and `iconv` can do this:
```bash
iconv -f ISO-8859-1 -t UTF-8 input.feature > output.feature
```

**Upstream status**: By design for now. UTF-8 is the de facto standard for source files. Supporting legacy encodings adds complexity with minimal benefit. May revisit if real-world demand emerges.

---

## E006: Pickle Extensions (ShiftLefter-only)

**Date discovered**: 2026-01-05

**Source**: ShiftLefter pickler (`shiftlefter.gherkin.pickler`)

**Description**:
ShiftLefter adds several fields to pickles that are **not part of the Cucumber Gherkin standard**. These are ShiftLefter extensions for enhanced traceability, particularly for Scenario Outline provenance.

**Pickle-level extensions:**
- `:pickle/template-name` — For outline-generated pickles, the name of the originating Scenario Outline (nil for regular scenarios)
- `:pickle/row-index` — 0-based index of the Examples row that generated this pickle (nil for regular scenarios)
- `:pickle/row-values` — Map of placeholder names to substituted values for this row (nil for regular scenarios)

**Step-level extensions:**
- `:step/template-text` — For outline-generated steps, the pre-substitution text with `<placeholders>` intact (nil for regular steps)
- `:step/origin` — Source of the step: `:feature-background`, `:rule-background`, or `:scenario`

**Impact**:
Tools consuming ShiftLefter pickle output should be aware these fields are non-standard. Downstream processors that expect strict Cucumber pickle format should ignore these fields or strip them before forwarding.

**Our workaround**:
The compliance projection layer (`shiftlefter.gherkin.compliance`) strips these fields when generating Cucumber-compatible output for compliance testing.

**Upstream status**: By design. These extensions enable ShiftLefter's traceability features (macro provenance, outline debugging, requirement linking).

---

## E007: ~~Canonical Formatter Normalized i18n Keywords to English~~ (RESOLVED)

**Date discovered**: 2026-02-05
**Date resolved**: 2026-02-06

**Source**: ShiftLefter canonical formatter (`shiftlefter.gherkin.printer/canonical`)

**Resolution**:
The canonical formatter now preserves original language keywords in formatted output. A French feature file with `Fonctionnalité:`, `Scénario:`, `Soit`, `Quand`, `Alors` will retain those keywords after canonical formatting. The `# language:` header is also preserved.

**Original issue (historical)**:
The canonical formatter previously normalized all i18n keywords to their English equivalents (e.g., `Soit` → `Given`, `Fonctionnalité` → `Feature`). This contradicted the behavior of every major Cucumber implementation (cucumber-jvm, cucumber-ruby, cucumber-js, SpecFlow/Reqnroll, Behave), all of which preserve original language keywords in formatter output.

The Cucumber ecosystem uses a dual-field design: `keyword` holds the original text (for display fidelity), while `keywordType` holds the semantic classification (Context/Action/Outcome). ShiftLefter's AST now follows this same pattern: `:keyword` for semantic type (English), `:keyword-text` for the original language keyword as written.

**Changes made:**
- Added `:keyword-text` field to Feature, Scenario, ScenarioOutline, Background, and Rule records
- Added `:language` field to Feature record (populated from `# language:` header)
- Printer uses `:keyword-text` for all keyword output
- Language header emitted when Feature has a non-nil `:language`
- 8 new i18n formatter tests (French keywords, roundtrip, idempotency)

---

## E008: Built-in Step Patterns Can Conflict with User-Defined Steps

**Date discovered**: 2026-02-07

**Source**: ShiftLefter runner step registry (`shiftlefter.stepengine.registry`)

**Description**:
Built-in browser step definitions (e.g., `:subject clicks {:css "..."}`) are always loaded into the step registry. If a user defines a custom step with the exact same regex pattern as a built-in, the runner will raise an ambiguous match error at execution time.

**Impact**:
Users who happen to define a step pattern identical to a built-in browser step will get an ambiguous match error. In practice this is unlikely — the built-in patterns use a specific SVO structure with subject extraction (`:subject verb object`) that custom steps rarely duplicate exactly.

**Our workaround**:
Use a different pattern for your custom step. The authoritative list of built-in patterns is `sl agent-doc builtins` (also published as the built-in vocabulary section of `docs/AGENT.md`).

**Upstream status**: By design. The registry intentionally rejects ambiguous matches to prevent silent wrong-step execution. A config-driven disable mechanism was considered (WI-033.004) but deferred indefinitely — the collision is unlikely and the error message is clear.

---

## E009: JUnit XML Has No Official Spec — We Target the Consumer Subset

**Date discovered**: 2026-07-08

**Source**: ShiftLefter JUnit-XML reporter (`shiftlefter.runner.report.junit`, sl-40to)

**Description**:
There is no single authoritative JUnit XML schema. The format is Ant-origin
folklore; every CI consumer (GitLab, GitHub, Jenkins, CircleCI) parses its own
de-facto subset. ShiftLefter's `--junit-xml` reporter deliberately targets the
common interoperable subset documented by `testmoapp/junitxml` and
`llg.cubic.org` — a flat `testsuites → testsuite → testcase` tree with
`<failure>`/`<error>`/`<skipped>` outcomes and `<system-out>` transcripts.
Anything that doesn't fit that flat model (rich step provenance, attachments)
is intentionally out of scope; it belongs to a future ShiftLefter-native rich
reporter, not to this lossy interop envelope.

Two behaviors that surprise consumers of stricter test tools:

- **Pending mirrors the exit code (D2).** A pending scenario is `<skipped>`
  when `:allow-pending?` is set (the run exits 0) and `<failure type="pending">`
  when strict (the run exits 1). In a single-group run the reporter never
  contradicts the exit code: the XML contains ≥1 `<failure>`/`<error>` iff the
  run's exit code is nonzero. In a multi-group run (`setup.clj`, N>1) that
  equivalence holds only for the groups that actually ran — see D3.
- **Planning error: no file, or an honest partial file (D3).** In a
  single-group run, a planning/config failure exits 2 and writes **no** JUnit
  file at all. In a multi-group run (since sl-xjx0's aggregation), a group's
  planning failure sets exit 2 but the OTHER groups still run, and each group's
  run-end rewrites the invocation-fixed file with every scenario seen so far —
  so the file exists, covers only the groups that ran (the failing group is
  simply absent), and can be entirely green beside a nonzero exit. Either way
  the exit code is the gate: a CI job that keys on the report's presence — or
  its greenness — must ALSO check the process exit code, or it will read a
  missing (or partial, all-green) report as success. Relatedly, `--dry-run`
  with `--junit-xml` (or `--html`) is refused at invocation — one stderr line,
  exit 2, no file (sl-7dq5): a dry run executes nothing, so it would otherwise
  print a success line and silently write no report.

**Impact**:
Consumers should not assume a formal XSD contract. We validate output against a
bundled community XSD in tests (`test/fixtures/junit/junit.xsd`) and prove real
CI ingest, but a consumer with an idiosyncratic parser may still need tweaks.
The failure-vs-error split is a v1 heuristic: a step error carrying an
`:exception-class` (any thrown exception) becomes `<error>`; everything else
(e.g. an invalid step return) becomes `<failure>`.

**Our workaround**:
Target the documented consumer subset; net correctness three ways (community
XSD, a `clojure.xml` parse-back property, and a real GitLab
`artifacts:reports:junit` ingest). Gate CI on the process exit code, not merely
on the report file's existence.

**Upstream status**: By design — there is no upstream to report to. JUnit 5's
Open Test Reporting is the forward-looking successor; we watch it but do not
build against it yet.

---

## E010: `<input type="file">` Has Two Roles — Chrome Says Button, Playwright Says Textbox

**Date discovered**: 2026-10-23

**Source**: The declared-identity read (sl-37b2) run live against the locator
playground's elements page on both browser backends: WebDriver's W3C Get
Computed Role through ChromeDriver 154, and Playwright 1.50's role engine
(`getByRole` / `ariaSnapshot`).

**Description**:
For the same `<input type="file">`, Chrome's accessibility tree computes the
role `button` (the control a user sees is the "Choose file" button), while
Playwright's own accessible-name-and-role engine reports `textbox`. Every other
control kind on the elements page agrees across the two engines (with the
`image`/`img` spelling folded by the framework). This is not a bug in either:
the HTML-AAM mapping for file inputs is underspecified and the two engines
implement different readings of it.

**Impact**:
A declared `:role` on a file-input element cannot be confirmed on both backends
by one declaration. `:role "button"` confirms under WebDriver and reports
`identity drift` under Playwright; `:role "textbox"` does the reverse. A suite
that runs both backends would carry a permanent warn-level finding for that
element whichever role it declares.

**Our workaround**:
The elements page keeps Chrome's answer (`button`) as its tag, because the
page's tags are "what Chrome computes". The playground's Playwright identity
self-check excludes `elements.input-file` (the one known engine disagreement;
named in the test). Authors: declare `:role` on file inputs with care — declare
only `:name` (the label is the same on both engines), or accept the finding on
the backend you do not run. The framework does not special-case the control: a
hand-rolled role reconciliation would be a third opinion, and the read's value
is that it is the engine's own.

**Upstream status**: Not reported. Playwright's engine follows its own
`roleUtils` mapping (file inputs are listed as textbox); Chromium follows its
AX mapping. Re-check when either changes; if they converge, drop the exclusion
and this entry.

---

## Template for New Entries

```markdown
## EXXX: Short Title

**Date discovered**: YYYY-MM-DD

**Source**: Where did this come from?

**Description**:
What's the issue?

**Impact**:
How does it affect us?

**Our workaround**:
What did we do about it?

**Upstream status**: Reported? Fixed? Wontfix?
```
