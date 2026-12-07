# Derived denials details

This page holds the exact rules behind [Derived denials](derived-denials.md).
Read that page first: it says what the feature is for, walks through one
small example, and shows how to read a result. Come back here when you need
the precise rule. An agent should read `sl agent-doc denials` and
`sl agent-doc denials-record` instead; those are written for an agent.

"The matrix" on this page is the whole set of checks: every page and
control you declared, against every user type.

The scope is the guide's:

Page and control level. It shows what the page offers each user, not what
the server would do if asked. It does not yet test whether one user can
reach another user's data, and it does not test the API.

## What you declare

One file, `sl/expectations.edn`, beside your config:

```clojure
{:expectations/version 1
 :default {:expect :denied/redirect :element :denied/absent}
 :denial-classes
 {:denied/redirect  {:desc "sent to Login"
                     :signatures {:web {:url-not :region :region-visible "Login"}}}
  :denied/cancelled {:desc "a signed-in member is sent home"
                     :signatures {:web {:url-not :region :region-visible "Home"}}}
  :denied/absent    {:desc "the control is not rendered"
                     :signatures {:web {:element-absent true}}}}
 :allowed
 {"Home"           :any
  "Login"          #{:visitor}
  "Editor"         #{:member}
  "Nav.newArticle" #{:member}}
 :cells
 [{:region "Login" :subject :member :expect :denied/cancelled}]}
```

In a signature, `:url-not :region` means the address has left the page
being checked, and `:region-visible "Login"` means the Login page is
recognized: together, "sent to Login".

Four parts. `:allowed` says who may reach each page, and — a key with a
dot — who is shown each control. `:default` says what everyone else gets:
a refusal class for a page, another for a control. `:denial-classes` are
the ways *this* application refuses, each with a signature a browser can
see. `:cells` are the rows that differ from the default. That is the whole
declaration; the user types come from your subjects glossary, where each
declares how it logs in: `:auth :none` for a fresh anonymous browser, a
macro recipe for a login through the app's own form, or a project
function (`{:fn my.ns/login}`) that is handed the fresh browser and logs
it in by whatever door the app has — a token, a seeded cookie — and fails
only by throwing.

Two optional parts. A control the app renders but grays out is a refusal
of its own kind: a class whose signature is `{:element-disabled true}` —
the control is rendered and the browser reports it not enabled — named on
a row (`{:element "Members.invite" :subject :user :expect
:denied/disabled}`). A page the matrix cannot reach cold (Checkout needs
a cart) goes under `:not-checked` with the reason in source
(`:not-checked {"Checkout" "needs a cart; no cold door"}`): no check is
planned, no warning is printed, and every report names the page and the
reason among the bounds.

A third optional part: `:defaults` (plural) gives one user type its own
page refusal, where `:default` gives one for everybody.
`:defaults {:member {:expect :denied/forbidden}}` says a member who is
refused a page gets that class (a "not allowed" screen, say), while every
other type still gets the file-wide default. For a page and a user type, the refusal
expected is the first of these that exists: a `:cells` row naming that page
and type, then the type's `:defaults` entry, then `:default`. It covers
pages only: a control is refused by `:default :element` or by a `:cells`
row for that control.

## What is derived

Every page in `:allowed` crossed with every declared user type is a
check: an allowed check for the types listed (arrive, expect the page
recognized by its address and its landmark: pick a landmark the refused
version of the page does not show), a denial check for the rest
(arrive, expect the declared refusal). Every control crossed with every
type is a check too: shown for the types listed, refused for the rest. A
page with an address that `:allowed` never mentions is named as unmeasured
and never fails. Nothing here presses anything: the matrix opens addresses
and reads.

Each logging-in type is bracketed by its proving pages — a page it is
allowed on, at landmark grade, that the anonymous type is refused. Let in
there first and last, the type was logged in for the whole session; refused
there, its matching denials are vacuous by name and do not count. A
refused control is watched for 5 s after its page settles, once per page,
and must stay absent (or disabled) throughout before it counts. An absent
control is demonstrated only when some other type's shown check saw the
same control in the same run: a wrong locator is absent for everyone. A
disabled control is demonstrated only when some allowed type saw the same
control enabled: finding it proves the locator, not that the graying-out
is about who is looking. A control shown to its user but disabled is not a
failure — a Save button on an empty form is disabled for everyone, and
since the matrix never presses anything it cannot tell "disabled by state"
from "wrongly refused"; the report says `shown, disabled`. A page nobody
is allowed on (`"Retired" #{}`) is a claim about an address, not a page:
no declared user is ever let in, so the page itself is never seen, and
each denial there says so — `only the refusal was seen: no user type is
let in here`.

## How to read the result: patterns and limits

The console sample these passages refer to is on the guide, under
[How to read the result](derived-denials.md#how-to-read-the-result).

Two patterns the report is written to make recognizable. An application
that logs the user out when it refuses — by design, or by the commoner
accident of answering a refused request with "not signed in" and a blanket
handler that wipes the token — gives a red run that counts no denial;
the vacuous clause then says where the session was lost and what was
checked in between (`member: session lost during the run — somewhere
after Editor [proved] and before Settings [failed]; checked since: Admin,
Reports, Nav.admin`). And a control with `aria-disabled` but no native
disabled state reads as enabled on the WebDriver backend (the native HTML
state) and as disabled on Playwright (which counts `aria-disabled` too).
The two differ by design, each keeping its own framework's meaning of
"enabled"; the errata entry is sl-d5c4 in
[INSTALL-TIERS § Errata](INSTALL-TIERS.md#errata-where-the-backends-answer-differently-by-design),
with the measured table and the ways out. A project that needs one answer
declares `:element-disabled` only for controls the application disables
natively, or tests on one backend.

A page can also move on while its controls are looked for (a delayed
redirect). At the last look of a page's controls, the page's own
recognition is checked again (its address and landmark, or its address
alone when it declares no landmark). If it no longer holds, those checks
read `page lost: Admin was no longer showing at the last look (the browser
was at /login); this window is discarded`: an unclassified cell that
credits neither a denial nor an escalation and fails the run.

**Limit (errata, sl-t7l1):** a page that re-renders while its controls are
looked for, and keeps its address and landmark, cannot be detected; that
window counts. A page with no landmark is checked by its address alone, so
a different page served at the same address is not detected either.

### A page that flashes before its refusal

The matrix does not check for flashes: a page seen before its refusal is
recorded when it is seen, and seeing none proves nothing; flash checks
belong in explicit regression tests. Each visit is named by what the page
SETTLES as. When an earlier look happened to see the page let in before
the refusal took over, the check says so — "the page's landmark was
showing to guest at 0.0 s; the refusal was first seen at 0.4 s" — and the
record carries it as `:flash {:landmark-seen-at … :refusal-first-seen-at
…}` on the check's `:seen`. That is what was seen, not how long the page
was shown: it may have gone at any moment between those two looks. It is
never a failure, and the verdict does not change.

## Testing ownership by hand, today

The matrix above is about user TYPES: what a visitor and a member may
reach. It does not ask whether one member may touch another member's
object — Alice's article, Bob's account. Nothing derives that today; you
write it, and this is the shape that works (the worked example is the
Conduit proofs project's `ownership.feature`, sl-nmmz):

1. **Two actors of one type in one scenario.** `:member/alice` and
   `:member/bob` each get their own session; log both in.
2. **Make the object through the page as its owner, and capture its
   address.** The owner publishes the way any member does — the editor
   form, `clicks Editor.publish` — and the instant the click returns
   `captures the page address path matching /(?<articleAddress>\/article\/.+)/`
   binds the article's path from her browser (the capture polls, so a
   single-page app that moves the address after the click is waited for;
   the pattern names only the destination). For the editor's address she
   `clicks Article.editLink` and captures again. The other member then
   `opens the browser to {articleAddress}` — the dry run checks the
   producer as it does for every capture; no hook declares anything.
   **Cleanup.** Features that run after this one index into the seeded
   feed, so the object must be gone when the scenario ends, pass or fail.
   A hook whose After restores what its Before saw does it without knowing
   the object: the Before lists the owner's objects through the public API,
   the After lists them again and removes every one the Before did not see.
   It covers every failure point, including a publish that succeeded while
   the capture did not; its own failure is a hook error on the scenario,
   and the next run starts from a fresh database. (The Conduit proofs
   project's `sl/hooks.clj` is the worked example.)
3. **Probe each depth the page offers, and label it as the proxy it is.**
   The control: the owner is offered Edit, the other member is not
   (`should see` / `should not see` the element, on `{articleAddress}`).
   The address: the owner opening `{editorAddress}` is let in (her title in
   the form), the other member is sent away (`should be on Home`). Each
   check says what the PAGE does for each member — it is not the server's
   answer to an edit nobody got to make.
4. **Write the "unchanged" check only after a real attempt.** If the other
   member can reach a form holding the owner's text, type and submit, do
   it and then read the text back through the owner's browser. If the page
   stops him first — Conduit sends a non-owner Home as soon as it knows
   whose article it is — say so in the feature and stop; there is nothing
   to check unchanged.
5. **End with the sentence that says which means were tried and how
   deep.** On Conduit: the control and the editor address, through the
   page; the backend's own 403 on a non-owner's PUT sits below the page
   and is not exercised.

The `object level: NOT tested` line in the matrix report stays true: this
is a hand-written scenario beside the matrix, not a derivation.
