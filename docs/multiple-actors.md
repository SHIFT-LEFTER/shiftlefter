# Model Real Users and Sessions

Alice and Bob are both users — but not the same session. ShiftLefter models that
directly: each actor gets an isolated session, provisioned automatically.

## Actors are subject-first

Every step names its actor as `:type/instance`:

```gherkin
When :user/alice opens the browser to 'https://app.example.com/login'
And  :user/bob   opens the browser to 'https://app.example.com/login'
```

- **Type** (`:user`) — the role, used for glossary organization and display.
- **Instance** (`:alice`, `:bob`) — the **session key**. Each distinct instance
  gets its own browser session, with isolated cookies and state.

You don't wire any of this up: when ShiftLefter first sees `:user/bob`, it
provisions a fresh session for `:bob` and routes Bob's later steps to it. Same
config as a single actor.

## Declaring who can act

A subject glossary makes the cast explicit (and lets validation catch typos like
`:user/bbo` before anything runs):

```clojure
;; glossary/subjects.edn
{:subjects
 {:user {:desc "Standard application user" :instances [:alice :bob]}}}
```

Types with `:instances` group sessions under a role; singletons (no `:instances`)
are used directly. See [SVO.md](SVO.md) for the full model.

## Authenticated sessions that persist

When an actor needs a real, already-logged-in session that survives across runs,
have them **wear a costume** — a durable authenticated browser context — via `:wears`
on their entry in your subjects glossary:

```clojure
;; glossary/subjects.edn
{:subjects {:operator {:desc "Ops user" :wears :finance}}}
```

Costumes bind **per persona** too: give each instance its own jacket and two
actors of the same role can hold different authenticated sessions in one
scenario:

```clojure
{:subjects
 {:user {:desc "Standard application user"
         :instances [{:id :alice :desc "Account owner" :wears :alice-chrome}
                     {:id :bob :desc "Invited collaborator" :wears :bob-chrome}]}}}
```

A type-level `:wears` acts as a default every instance inherits; an instance's
own `:wears` wins. See [COSTUMES.md](COSTUMES.md). Working example:
[`examples/02b-browser-multi-actor`](https://github.com/SHIFT-LEFTER/shiftlefter/tree/main/examples/02b-browser-multi-actor).

## Two actors of one type and one object

When the question is not "may a member reach this page" but "may THIS member
touch THAT member's article", the matrix in [derived-denials.md](derived-denials.md)
does not derive it; you write it by hand, with both actors logged in, the
object made through the page by its owner, and its address captured from
her browser and handed on (the section above). The recipe, and what each
check does and does not show, is in
[derived-denials-details.md § Testing ownership by hand, today](derived-denials-details.md#testing-ownership-by-hand-today).

## Handing a page from one member to another

A page one member reached has an address, and the address is the handle the
other member needs. The capture verb reads it from the browser the way it
reads an element's text: `(?<name>...)` named groups in the pattern become
`{name}` bindings, the dry run checks each `{name}` has a producer before
anything runs, and the step polls — a single-page app moves the address
*after* the click returns, and the capture waits for it the way `captures
Checkout.total` waits for the text.

```gherkin
Scenario: Alice's article is hers to edit; Bob is offered no way in
  When :member/alice clicks Editor.publish
  And  :member/alice captures the page address matching /(?<articleAddress>\/article\/.+)/
  And  :member/bob   opens the browser to {articleAddress}
  Then :member/bob   should be on {articleAddress}
  And  :member/bob   should not see Article.editLink
```

Five frames read the parts of the address, all with find semantics against
what the browser reports (`http://host/article/the-slug?tab=comments#top`):

- `captures the page address matching /…/` — the whole address. The example
  above binds `/article/the-slug` out of it; `/(?<whole>.*)/` binds all of it.
- `captures the page address path matching /…/` — the raw path,
  `/article/the-slug`.
- `captures the page address parameter 'tab' matching /…/` — the value of
  the first `tab=` in the query, RAW, exactly as in the address
  (`en%20gb` stays `en%20gb`), so it goes back into a later address
  unchanged; `?flag` and `?tab=` are present with an empty value, so
  `/(?<tab>.*)/` binds `""`; only a missing name fails ("The page address
  has no parameter 'tab' — the address was …"). The name may itself be a
  `{binding}`.
- `captures the decoded page address parameter 'tab' matching /…/` — the
  same value decoded by the web's own query rule (WHATWG
  `URLSearchParams`): `+` is a space, `%XX` is UTF-8, a byte that is not
  UTF-8 becomes U+FFFD. Use it to compare with text the page shows; replay
  the raw one.

| In the address | Raw | Decoded |
|---|---|---|
| `t=ab+cd` | `ab+cd` | `ab cd` |
| `t=ab%2Bcd` | `ab%2Bcd` | `ab+cd` |
| `t=a%26b` | `a%26b` | `a&b` |
| `t=caf%C3%A9` | `caf%C3%A9` | `café` |
- `captures the page address fragment matching /…/` — the text after `#`.

The pattern is an inline `/…/`, or, as on the SMS step, `Intent.element`
for its declared `:shape`: an element with a `:shape` and an empty `:web`
binding (`{:bindings {:web {}} :shape "…"}`), which has no locator, so it can
be captured with but not clicked or read (the dry run says so). A captured whole address or a captured path
both go straight into `opens the browser to {name}` (a scheme-ful value
passes untouched; a path resolves against `:base-url`) and into
`should be on {name}`, which compares path and fragment — so hand it a path
only when the destination carries no fragment, or capture the address with
its fragment. Two cautions. The step reads the address the browser has
*now*: a pattern that also matches the address being left (`/(?<p>.*)/` on
the path, say) binds the old value at once, so write a pattern only the
destination matches, or put `should be on …` before the capture. And an
address with no `scheme://host` yet (a browser that has opened nothing
reports `about:blank`) fails the same way as any no-match, naming the
address.

A no-match fails as the element capture does — "The page address did not
match /…/ — the address was …" — on every report surface, after the
verification poll budget (`:timing`, 3 s by default).
