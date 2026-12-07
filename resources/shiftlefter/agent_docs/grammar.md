# The Authored Grammar

In a ShiftLefter step, punctuation is meaning. Every marker — quotes, braces,
slashes, a capital letter — tells the framework (and the next person reading
the scenario) exactly what a token is, before anything runs. There is one rule,
it holds in every slot, and it exists so that nobody ever has to guess:

- `'…'` (single quotes) — **content, literal, always.** The characters between
  the quotes, exactly as written, no matter what they look like.
- `Capitalized.dotted` (unquoted) — **structure.** A name from your glossary:
  an intent, an element, a location, a key. It must resolve at planning time;
  an unknown name is a plan error with a did-you-mean.
- `{name}` — **content in motion.** A value from the scenario data plane,
  captured earlier (or provided by a hook) and consumed here.
- `/…/` — **a content pattern, inline.** A regex to match against observed
  text; `(?<name>…)` named groups inside it produce `{name}` bindings. The
  same slot takes a `Capitalized.dotted` element reference instead, and then
  the pattern is the element's declared `:shape` — the primary form; inline
  is the escape hatch.
- Bare lowercase words — the step language itself (`fills`, `with`,
  `should see`).
- `:alice` / `:user/alice` — the subject, the actor whose session runs the
  step. `[:web]` at the head of a step — an interface tag naming the config
  instance the step executes on (its `:type` picks the vocabulary).

That's the whole grammar. A quoted token never resolves to anything; an
unquoted capitalized token always must. You can read any step cold and know
which parts are your app's vocabulary and which parts are this scenario's data.

## Two layers: structure and content

Everything stable about the system under test lives in the **structure layer**:
subjects, interfaces, intents and their elements, named locations, verbs, key
names. Structure is glossary-owned and closed-world — every structural token is
checked when the suite loads, and structure changes when your app changes
shape.

Everything that varies scenario-to-scenario lives in the **content layer**:
values you type in, text you expect to see, values captured at runtime and
carried forward. Planning validates content's *plumbing* — every consumed
`{name}` has a producer, every pattern compiles, every literal is unambiguously
literal — but never its *truth*. Whether the page really says "Welcome" is the
run's job.

## Slot by slot

### Element slots — structure only

`fills Login.code with '123456'` — the element is an unquoted glossary
reference. `Login.cdoe` is a plan error with a suggestion. A quoted
`'Login.code'` is not admitted here: element slots take vocabulary, not
literals, so the step doesn't match — and the undefined-step diagnostic
says why: if the unquoted name resolves in your glossary, "Did you mean
Login.code (unquoted)?", otherwise that the slot takes glossary refs, not
literals.

### Value slots — content only

`fills Login.code with '123456'` or `fills Login.code with {code}` — a quoted
literal or a binding token, nothing else. Some consequences worth knowing:

- `'{code}'` is the six characters `{code}` — quoted is literal, always.
- `'say "hi"'` is fine; a double-quote inside a single-quoted literal is an
  ordinary character.
- `'Don''t have an account?'` — a literal `'` inside a literal is written
  doubled, SQL-style: `''` inside a nonempty literal is one quote character.
  The doubled pair must be adjacent, which is what keeps steps with several
  quoted slots unambiguous. `''''` is the one-character literal `'`. There
  are no backslash escapes — `''` is the whole escape grammar.
- `"x"` (double quotes) is **reserved** — it is not a quote form in this
  grammar, and the step won't match. The diagnostic teaches the rule and,
  when swapping the quotes would produce a real step, quotes the corrected
  text.
- `'x` (unbalanced quote) won't match either; the diagnostic says the
  literal may be unclosed, with the closed form when that fixes the step.
- `''` (empty literal) is not admitted — "put nothing in the field" wants a
  verb (`clears`), not an empty value. The diagnostic points at the verb,
  naming your element when it can: "to empty a field: clears Login.code".
  (Only the *bare* `''` is refused; inside a nonempty literal, `''` is the
  doubling escape above.)
- `with Welcome` (unquoted ref-shape in a value slot) matches nothing — there
  is deliberately no named-value registry.
- Binding names are born as Java regex group names: a letter, then letters and
  digits. `{order-number}` is impossible (no hyphens); `{orderNumber}` is the
  convention.

### Location slots — and why `exactly` is different

`opens the browser to Login` (a located intent), `to '/login'` (a literal),
`to {resetLink}` (a captured URL — the magic-link flow). Location slots accept
both layers, and the two location assertions split on purpose.

**Relative literals resolve against `:base-url`.** A schemeless literal —
hand-typed or captured into a `{token}` — resolves per RFC 3986 relative
resolution against the interface's `:config :base-url`: `'/login'` is
root-relative, `'Login'` becomes `…/Login`, and an absolute URL passes
through untouched. (One RFC consequence worth knowing: `'example.com'` is a
relative *path*, so it resolves to `…/example.com` — a host needs its
scheme.) This applies where a full URL is required — navigation and
`exactly` — and there the framework tells you when it can't: a relative
literal with no `:base-url` configured is a structured error naming both
exits (add `:base-url` to the interface config, or use an absolute URL).
Region assertions compare regions, so they never need a host — `should be
on '/secure'` works with or without a `:base-url`.

One guard rail on the boundary between the layers: quoted is literal, always —
so `to 'Login'` is the literal path `Login` (resolved like any relative
path), not the named location and not its declared `:location`. When the name
inside the quotes actually resolves as a named location in your glossary,
validation warns with "Did you mean Login (unquoted)?" (under the same
`:unknown-object` setting as the other location-ref checks).

**A named location is a region, not a URL.** When you declare that `Login`
lives at `/login`, you're naming *every URL that counts as being there* — with
tracking parameters, with a `?next=` redirect target, with a session token in
the query string. `should be on Login` asks one question: is the browser
somewhere in that region? That's almost always what a scenario means. A
declared path may be a pattern: `/article/:slug` names a region whose second
segment is any one non-empty value, and a trailing `*` (`/docs/*`) takes
whatever follows, zero or more segments, so `/docs` itself is on-region —
nothing else is admitted (no regex, optional segments or query routing; a
bad spelling is a load error naming the file, and another router's
parameter spelling — `/article/<slug>`, `/a/[id]`, `/a/$id` — or a raw space
is refused with how to write it: a parameter is a whole `:name` segment, a
space is percent-encoded). `should be on Article` then
matches any slug, while `opens the browser to Article` is a planning error
naming the intent's def-site, because nothing fills the parameter — reach such
a region by affordance (click the link that leads there), or let a fixture
assemble the URL programmatically through `resolve-location-with-params`,
which inserts values verbatim, with no percent-encoding. An intent may also
name its LANDMARK — `:landmark :publish`, one of its own elements or a set
of them — the thing that, seen, means the browser is really there; the
derived-denials matrix recognizes a page by address AND landmark and grades
a page without one as address-only. The landmark is looked for, so it must
be an element with a locator (a `:shape`-only element is refused). Scenario
steps do not consult it: `should be on Login` is the address test,
unchanged. An intent file is one map, and every key in it is one the loader
reads: a second form, or a key such as `:rol`, `:landmarks` or `:locaton`, is
a load error naming the file and the likeliest key you meant; every
element's `:web` binding must be a locator (`{:css …}`, `{:xpath …}`,
`{:id …}`, `{:testid …}` …), so `{:csss …}` fails at load, not at the step.

**`should be on exactly` compares one URL value, character by character** —
scheme, host, path, fragment, and the full query string. That's the right tool
when the URL itself is the observed behavior: the address a magic link opened,
a redirect target you captured a moment ago.

So why does `exactly` refuse a name like `Login`? Because a region doesn't
carry the details a full-URL comparison needs. If `exactly Login` were
admitted, the framework would have to fill in the missing parts — and every
fill-in is a hidden assertion you never wrote: *no query string*, *no
fragment*, *this exact host*. A test that asserts things its author never said
is worse than a test that fails loudly. So `exactly` takes only values — a
quoted URL or a `{captured}` one. A relative value resolves against
`:base-url` first (so `exactly '/login?a=1'` is expressible without
hardcoding a host — the base fills in scheme and host, which *you* declared,
not the framework guessed); with no `:base-url`, a non-full-URL value fails
structurally, naming both exits and pointing at the region assertion you
probably wanted.

### Text slots — content only

`should see the title 'Welcome'` — free text is content, so the slot takes a
quoted literal or a `{binding}` token. `'Dashboard.home'` in a text slot is
the literal string `Dashboard.home`, even though it looks like a reference —
quoted is literal, always. An unquoted bare word here is reserved (a future
release may add named text); today it matches nothing.

### Key slots — structure, from a closed set

`presses Enter` — key names are W3C `KeyboardEvent.key` values, the browser
interop standard, validated at planning time with did-you-mean. The full set:

`Enter` `Tab` `Escape` `Backspace` `Delete` `Insert` `Home` `End` `PageUp`
`PageDown` `ArrowUp` `ArrowDown` `ArrowLeft` `ArrowRight` `F1`–`F12` `Shift`
`Control` `Alt` `Meta` `Pause` `Clear` `Help` `Cancel` `Space`

One deliberate deviation, and only one: `Space`. The W3C key *value* for the
spacebar is the literal character `" "`, which has no name — and a quoted
invisible whitespace character would be the least legible token this grammar
could produce. So the spacebar answers to `Space`.

- `presses 'g'` — a quoted single character presses that character key (the
  keyboard-shortcut case, unreachable through `fills`).
- `presses ''''` — the doubling rule applies in every quoted slot, so this
  presses the apostrophe character key.
- `presses 'abc'` — a plan error: pressing is one key; entering text is
  `fills`.
- Chords (`Cmd+A`) and key sequences are not yet part of the grammar.

### Matcher slots — patterns, and who binds

An element can declare the shape of the text it owns, once, in the intents
glossary:

```edn
{:intent "Reset"
 :elements {:smsCode {:bindings {:sms {}}
                      :shape "verification code is: (\\d{6})"}}}
```

`:shape` is regex source, compiled at planning time. A shape with exactly
**one** group binds its value to the element's own name — so the scenario
reads end to end with no second file open: `receives an SMS … matching
Reset.smsCode` produces `{smsCode}`, and `fills Login.code with {smsCode}`
consumes it. A shape with several groups names each one (`(?<orderNumber>…)`)
and those names are the tokens. The SMS element's `:sms` binding is empty: a
message is a readable with no locator, and the shape is all it has. An element
name that carries a single-group shape must be lowerCamel (`smsCode`, not
`sms-code`), because binding names are; element names otherwise read in kebab
or lowerCamel.

### Declared identity — the role and name beside the binding

An element can also declare what it *is*, beside how it is *found*: the
accessibility role and accessible name the browser computes for the control.

```edn
{:intent "Checkout"
 :elements {:submit {:bindings {:web {:testid "checkout.submitOrder"}}
                     :role "button"
                     :name "Place order"}}}
```

The binding finds the element; the declared pair confirms it is still the
control you meant. The pair is read live on every resolution of a declared
element, on both browser backends, before the step's own action and without
caching: a page that still has the attribute but has lost the button behind
it is a regression the attribute alone would stay green through. Either key
suffices — `:role` alone checks the role, `:name` alone the name, both check
both. Names compare exactly after whitespace normalization; `:role` must be
a WAI-ARIA role (`button`, `textbox`, `link`, `heading`, …), validated when
the glossary loads. A declared key whose live value is absent (no role, an
empty name) is the same finding as a mismatch: missing means different.

Every declared resolution ends in one of three visible outcomes: confirmed
(nothing printed), drift or missing (the pair differs or is absent), or
unverified (the read could not complete — a stale element, a driver error,
or an element the pre-read did not see that the step then found). When a
read cannot complete the occurrence is reported as unverified, never
assumed. Every finding is reported the same way at every level: one stderr
line per element per run with the occurrence count, an `:identity-lints`
entry under the EDN summary's `:diagnostics`, and the finding on the step in
the HTML report. The `:identity-drift` enforcement kind decides what else
happens. `:warn` (the default): the step still acts and its status never
changes. `:error`: a drift or a missing value FAILS the step — the read
polls within the step's own deadline first (a label mid-render may settle;
the verify default is 3000 ms), then the step fails as an assertion with the
finding as its error (`identity drift for Checkout.submit: declared button
"Place order", found button "Pay now"`) and the op never runs on that
element; the scenario is `:failed`, exit 1, later scenarios continue. An
unverified read (stale, detached, a driver error after the reader's own
retry) at `:error` polls the same way, then fails the step before the op
runs, as an OBSERVATION (`:error/class :observation`, message
`identity unverified for Checkout.submit: identity unverified — element
stale at read time`): the read was never made, so nothing about the app
was shown wrong — the scenario reads `:error`, the run exits 4. A read that
becomes possible inside the deadline passes. An element that is not there
yet keeps the op's own error at every level. At `:warn` an unverified read
is reported and never changes the step. `:off` skips the read. `:all
:error` and `:all :off` reach this kind; a named `:identity-drift` key wins
over `:all`. An element that declares neither key takes exactly the path it
took before: no read, no extra driver command, nothing reported.

Four step families share the matcher slot, and they divide cleanly by what
happens to named groups:

- `captures Checkout.total` — assert **and bind** by the element's declared
  shape: the step fails unless the element's text matches, and every named
  group becomes a `{binding}`. `captures Checkout.total matching /\$(?<total>[0-9.]+)/`
  is the inline form for a one-off pattern. Both on one step is a plan error
  (two declarations of one shape, both sites named); `captures` on an element
  with no shape and no clause is a plan error pointing at the element's line
  with both exits. A `captures` whose pattern has *no* named groups is a plan
  error — a capture that binds nothing has lost the verb's point — and the
  error points you at the assertion below.
- `should see Order.total matching /\d+\.\d{2}/` — **assert only**: format
  assertions (order-number shapes, prices, dates) without inventing a
  throwaway binding. Unnamed groups are the expected shape here. A *named*
  group written inline in this frame is a plan error pointing back at
  `captures`: named groups produce bindings everywhere, and a frame that
  binds nothing can't quietly ignore one. `should see Confirmation.code
  matching Reset.smsCode` — a declared shape as the assertion — is fine:
  the step shows a structure reference, not a producer marker, and still
  binds nothing.
- `receives an SMS … matching Reset.smsCode` (or `matching /code (\d+)/`) —
  the polling assertions accept either shape; all-unnamed inline just earns
  a notice, since `/(\d+)/` plausibly meant `/(?<code>\d+)/`.
- `captures the page address matching /(?<articleAddress>\/article\/.+)/` —
  **bind from the browser's address**, not an element: the whole address as
  the browser reports it, or with `the page address path`, `the page address
  parameter 'tab'` (RAW, as in the address, so it replays unchanged; `?flag`
  and `?tab=` are present and empty), `the decoded page address parameter
  'tab'` (WHATWG-decoded: `+` a space, `%XX` UTF-8, for text) and `the page
  address fragment`, one part of it. The pattern is inline `/…/` or
  `Intent.element` for its `:shape` (an element with an empty `:web`
  binding, as on the SMS step), the same poll as `captures` on an
  element (a single-page app moves the address after the click returns),
  the same all-unnamed error. The step reads the address the browser has
  now — match only the destination, or put `should be on …` first. A
  captured address or path goes straight into `opens the browser to {name}`
  and `should be on {name}`.

A shape is read through the element's binding on the interface that runs the
step: `captures` on the web wants a `:web` binding, an SMS receive wants
`:sms`. Inside any matcher, an embedded `{binding}` token interpolates as the
*escaped literal text* of its value — never as regex syntax; a shape may not
contain one (the glossary is scenario-independent — `\{word\}` is a literal
brace pair). A malformed pattern, inline or declared, is a structured plan
error.

## When a step doesn't match

An undefined step isn't reported bare. The diagnostic classifies why the text
missed and teaches the rule it broke — at most one hint per step:

- double quotes in a slot → literals use single quotes; double quotes are
  reserved
- an unbalanced single quote → the literal may be unclosed (and when doubling
  an interior quote would produce a real step — `'friends' page'` →
  `'friends'' page'` — the hint offers exactly that)
- an empty literal (`''`) → emptying a field wants the `clears` verb, and
  the hint names your element when it can
- an undoubled apostrophe inside a literal (`'Don't stop'`) → a literal
  quote is written doubled (`''`), with the doubled step quoted when that
  repair matches
- quoted ref-shaped content → quoted is literal, always; with a glossary
  check for "Did you mean X (unquoted)?"
- bare words where a value slot expects a value (`fills X with the SMS
  code`) → value slots take a quoted literal (`'...'`) or a binding
  (`{Name}`); offered only when quoting the tail produces a step that
  actually matches
- an undefined step with no structured tokens at all — no `'...'` literal,
  no `{...}` locator, no `Object.ref` — ending in sentence punctuation →
  it probably wasn't meant as a step. Description prose ends at the first
  step keyword (`Given/When/Then/And/But`, or `*`), so prose that opens
  with one lexes as a real step; move prose above the first step or
  rephrase it. Teaching-only — no repair makes prose match, so there is
  never a did-you-mean

When repairing the text produces a step that actually matches, the hint quotes
the exact corrected step. Apostrophes inside *unquoted* words (`the user's
name` outside any literal) never trigger any of this, and a `"` inside a
single-quoted literal stays an ordinary character.

For tooling, the EDN report carries the same hint machine-readably on each
undefined issue: a `:hint` map of `{:type :grammar/… :suggestion "…"}` plus
`:repaired-text` (present only when a repair produced a real match) and
`:did-you-mean`. The envelope is stable; the set of `:type` values grows as
new hint families land — dispatch on the types you know and fall back to
showing `:suggestion`.

## Reserved, on purpose

Some forms are held back deliberately, so today's no-match is tomorrow's
compatible extension:

| Form | Status |
|------|--------|
| `"double quoted"` anywhere | Reserved — not a quote form; won't match, and the hint says so |
| Unquoted bare word in a text slot | Reserved for future named text — won't match; the hint offers the quoted tail when that would |
| Unquoted name on `should be on exactly` | Reserved — see the region explanation above |
| `+` in a key slot (chords, sequences) | Parked pending a real need |
| `''` empty literal | Not admitted bare — the hint points at `clears`. Inside a nonempty literal, `''` is one literal quote (SQL-style doubling) |

## What `--dry-run` promises

Planning (and `sl run --dry-run`) guarantees: every structural name resolves,
every step is a known frame, every consumed binding has a producer, every
matcher compiles, every literal is unambiguously literal. It does not promise
any assertion passes. **Dry-run truth is structural truth** — the run supplies
the rest.
