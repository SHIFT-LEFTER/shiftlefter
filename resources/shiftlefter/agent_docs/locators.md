# ShiftLefter Locator Policy

Prefer intent references when accepted truth exists. An intent reference points
to a named project object or region and lets the project own how that object is
located for each interface.

Raw EDN locators are a fallback, not the normal authoring target. They are useful
for experiments, tiny examples, and cases where no accepted intent exists yet.
They are also easier to make brittle.

Do not replace an accepted intent reference with a raw selector just because the
raw selector is visible in a page. That loses project vocabulary and makes future
maintenance harder.

If an object is missing from accepted intents, record the gap and use the
bootstrap/reconciliation workflow. Do not silently promote a guessed locator into
accepted truth.

The same preference applies to URLs: navigation and region assertions
(`opens the browser to`, `should be on`) accept a bare intent name (`Feed`,
unquoted) resolved via the intent's `:location` binding plus the interface's
`:config :base-url` — prefer that over hardcoding URLs in step text. Quoted
values are always literals (quoted = literal, bare = ref — the same rule as
element slots); literal URLs remain the fallback, exactly like raw EDN
locators.

## Choosing a web locator strategy

The above is intent references vs. raw locators. This is which raw locator to use
once you reach for one — authoring an intent's web binding, or a tiny example with
no accepted intent yet.

A locator is a hypothesis about what stays stable. Bind to the most stable thing
you are committed to keeping true about the element. Brittleness is not one axis:
a break on a cosmetic refactor is noise; a break because an element lost its
accessible name is signal. Prefer locators readable as intent — legible locators
are repairable.

Two rankings; which applies depends on whether you can change the markup.

You control the source (can add/enforce markup):

1. Dedicated automation attribute (`data-testid`/`-test`/`-cy`/`-qa`) — canonical,
   paired with role + accessible name as validation.
2. ARIA role + accessible name.
3. Label (form fields).
4. Stable human-authored id (never hashy/generated).
5. Visible text (when the text is the requirement).
6. CSS attribute / light structural (`button[type=submit]`).
7. CSS class / layout — scoping prefix only, never identity.
8. XPath — last resort, relational/axis only.

You cannot modify the app (third-party/legacy — borrow, do not manufacture):

1. ARIA role + accessible name.
2. Label.
3. Visible text, scoped.
4. Stable id (only if human-readable, stable-looking).
5. CSS attribute selectors (`[name]`, `[type]`, `[aria-*]`, `[href]` over classes).
6. CSS class / structure (only if semantic and stable).
7. XPath (tables, sibling relations, ugly DOMs — scope it, mark fragile).

The dedicated attribute is canonical when you own the markup because this durable,
agent-maintained, often multi-locale layer pays most of its cost in maintenance
churn, and an owned contract — a `data-testid`, effectively an API endpoint in the
DOM — insulates against the copy/layout/i18n changes that otherwise force
re-derivation. The price: a test-id can stay attached while the real control
breaks, so always pair it with role + name as validation, and name by product
intent (`domain.object.action`, e.g. `checkout.submitOrder`), never by
implementation (`greenButton`). Enforce uniqueness.

Match exactly the set you mean — often one element, sometimes a known collection
you index into. Aim for a count you can state in advance, not an unpredictable one.

The agent or user may always override the default for a given element. Record why.

Other interfaces (iOS, Android, REST, …) narrow the menu but keep the rule: bind
to an owned, intent-named contract over incidental structure. Carry the
philosophy, not the literal web ranking.

Full justification and the change-behavior evidence table: `docs/LOCATORS.md`.

## Nested matches: the nearest enclosing instance

A collection's component may nest inside another instance of the same shape
(a post that quotes a post). When two instances share a binding, **a match
belongs to its nearest enclosing instance**: resolving `Thread.posts[1].author`
excludes the quote's author, although both are `span.author`; a count of
`Thread.posts[1].author` is 1; `Thread.posts[1].quoted[1].author` is the
quote's author.

- Pruning happens only at DECLARED collections — the boundary is the set of
  the component's declared collection selectors, so it is structure you wrote
  down, not a guess. An undeclared lookalike inside the instance is a loud
  ambiguous-element error: declare it or address it.
- The same holds for a plain element anywhere (sl-jmks): a step that needs
  ONE element — a click, a fill, `should see X`, every `with text` / `value`
  / `attribute` / `enabled` / `matching` read, `should not see X` — fails
  with `:intent/ambiguous-element` when its locator (an intent element or a
  raw `{:css …}`) matches two or more, on both backends, at once (it is not
  waited out). Index it (`[1]`), narrow the locator, or use the count step
  (`should see 2 X elements`), which counts every match.
- Any locator kind works for elements and for collection selectors (CSS,
  `:testid`, XPath, …). The boundary is a set of elements, not a CSS
  selector; one script per hop on both backends, a fixed number of driver
  messages however many candidates.
- An XPath inside an instance never returns an element outside it, on both
  backends, whether or not the instance's component declares collections. An
  absolute `//li` keeps the instance's own matches; a document-positional
  `(//li)[1]` usually matches nothing inside an instance (write `.//li[1]`);
  an upward `../h2` finds nothing.

The long form with the worked example is `docs/LOCATORS.md` § Nested matches;
the live example is the locator playground's nesting page
(`/playground/nesting`, "Quoted posts") and `examples/05-nested-self-rooted` /
`examples/06-nested-parent-anchored`.

## One root, one instance

An intent's `:root` locates THE instance of that intent, and a collection
declared `:cardinality :one` holds one. When either finds several, the step
fails at once (never waited out, never the first) — `:intent/ambiguous-root`
or `:intent/ambiguous-collection` — and the message names the count and the
ways out (sl-xcrv). On a page with a header mini-cart and the page cart, both
`.cart`, an intent `Cart` with `:root {:web {:css ".cart"}}` refuses
`Cart.total`:

- **Different things that share a selector** (the usual case: a mini-cart is
  not the cart) are different intents, each with a root that matches only it:
  a tighter selector, or one anchored inside a parent (`header .cart` /
  `main .cart`). An XPath that forces the position
  (`(//div[contains(@class,'cart')])[2]`) is the last resort.
- **Instances of the same thing** are a collection of a parent intent,
  indexed: `{:intent "Page" :collections {:cart {:intent "Cart"}}}` makes
  `Page.cart[2].total` the second cart (with no `:selector` the collection
  finds its instances by `Cart`'s own `:root`; with one, by that).
- A `:cardinality :one` collection that finds two says the page broke the
  declaration: index it, or tighten its `:selector` (or the component's
  `:root`).

Against an app you cannot change there is always a way to force the
position, and the index grammar is it. The long form is `docs/LOCATORS.md`
§ One root, one instance.

## A `[*]` address is a set

`Feed.post[*].badge` names **every match of the rest of the address in every
instance, flattened in page order**. Inside each instance, a bare last segment
takes every match, and an indexed one takes that match if the instance has it.
An instance where a step finds nothing contributes nothing. A broken reference
in any instance (ambiguous hop, unknown name, bad locator) is an error for the
whole address. On a page whose three posts show 1, 0 and 1 badges:

- **Count steps** count the set: `should see 2 Feed.post[*].badge elements`
  passes; `should see 3 …` fails with `Expected 3 elements but found 2`.
- **`should not see`** passes only when no member is visible (an empty set
  passes): `should not see Feed.post[*].badge` fails with `Expected element to
  NOT be visible: Feed.post[*].badge (2 of 2 matches visible)`.
- **Every other element step** needs one element and refuses `[*]` at once
  with `:browser/target-cardinality` (`should see Feed.post[*].badge`). Index
  it (`[1]`) or use the count step.

The long form with the example page is `docs/LOCATORS.md` § A `[*]` address
is a set.
