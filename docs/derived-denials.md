# Derived denials: what you declare, what runs, what it shows

Most test suites check that each kind of user can get where they should.
Few check the other half, that each one is kept out of where it shouldn't
go. Those checks multiply, every page and every button times every kind of
user, so they rarely get written by hand.

Declare who may reach each page and control you want to test. ShiftLefter
derives every denial and checks each one in a real browser, as each kind
of user.

A control is any single element on a page: usually something a user acts
on (a button, a link, a form field), but a line of text, an icon or an
image works the same way.

You write one file: for each page and control you want to test, which user
types are allowed, and how this app refuses everyone else (sent to Login,
or the button simply isn't there). ShiftLefter logs each user type into its
own fresh browser, opens each of those pages and reads what it shows. After
the login it never clicks anything. A denial counts only when the same
browser was shown to be logged in.

Page and control level. It shows what the page offers each user, not what
the server would do if asked. It does not yet test whether one user can
reach another user's data, and it does not test the API.

What you need first: a ShiftLefter project whose glossary names your user
types (`sl/glossary/subjects.edn`, each with how it logs in) and your pages
(one intent per page, with its `:location`).
`examples/09-derived-denials/sl/glossary/` is the smallest complete one.
It has to be an app ShiftLefter can open in a fresh browser for each user
type, so not one it attaches to while it runs (`:cdp-endpoint`).

Where to go next. To try it: `examples/09-derived-denials`, a small bundled
site with a one-line edit for every answer the matrix can give. New to
ShiftLefter: [Add Your First Browser Behavior](browser-getting-started.md).
The exact rules: [Derived denials details](derived-denials-details.md). For
an agent: `sl agent-doc denials`, and the record, key by key, in
`sl agent-doc denials-record`.

## How it works, in short

This section is simplified on purpose. It follows one example: a site with
two kinds of user, a visitor (not logged in) and a member (logged in), an
Editor page for members only, and a New Article link that only members are
shown. The exact rules are in
[Derived denials details](derived-denials-details.md); an agent should read
`sl agent-doc denials` instead.

You declare one fact: Editor is for members. ShiftLefter derives a check
for every kind of user from it. The member must be let in. The visitor must
be refused, in the way you said this site refuses (here, sent to Login).
Every page you list gets a check for every kind of user, and so does every
control. The whole set is called the matrix. A check opens an address and
reads the page; it presses nothing.

A refusal means something only if the browser was logged in. If the
member's login failed and nobody noticed, the member would be sent to Login
from every page, as a visitor is, and any check that the member is kept out
of some other page would pass for the wrong reason. So each login is
proved. Before and after a member's other checks, ShiftLefter opens a page
that members are allowed on and visitors are not (here, Editor). Let in
both times, the member was logged in throughout, and the member's denials
count. Refused either time, the run fails on that page, and those denials
are reported as vacuous: they prove nothing, so they are left out of the
count.

A control gets two more safeguards, because "not there" is easy to see by
mistake. First, a page can add a control a moment after it loads, so one
quick look could miss it. ShiftLefter keeps watching for 5 seconds after
the page settles (comes to rest on what it is going to show), and the link
must stay missing the whole time. Second, a test that looks for the link in
the wrong place finds nothing, for anyone. So "the visitor is not shown New
Article" counts only when the member was shown the same link in the same
run.

## What you declare

One file, `sl/expectations.edn`, beside your config. This one is cut down
to show the idea; the full sample is on the
[details page](derived-denials-details.md#what-you-declare).

```clojure
{:expectations/version 1
 :default {:expect :denied/redirect :element :denied/absent}
 :denial-classes
 {:denied/redirect {:desc "sent to Login"
                    :signatures {:web {:url-not :region :region-visible "Login"}}}
  :denied/absent   {:desc "the control is not rendered"
                    :signatures {:web {:element-absent true}}}}
 :allowed
 {"Home"           :any
  "Editor"         #{:member}
  "Nav.newArticle" #{:member}}}
```

In a signature, `:url-not :region` means the address has left the page
being checked, and `:region-visible "Login"` means the Login page is
recognized: together, "sent to Login".

Three parts. `:allowed` says who may reach each page and, where the key
has a dot, who is shown each control: `"Nav.newArticle"` is the New Article
link in the navigation bar. `:default` says what everyone else gets: one
kind of refusal for a page, another for a control. `:denial-classes` are
the ways *this* application refuses. Each has a signature, which is what a
browser can see when that refusal happens.

The user types (`:member` here) come from your subjects glossary, where
each one says how it logs in.

The [details page](derived-denials-details.md#what-you-declare) has the
rest: rows that differ from the default (`:cells`), a control that is
rendered but grayed out, a page the matrix cannot reach, and the three ways
a user type can log in.

## How to read the result

Every line quoted below is from a run on the pre-existing application the
feature was demonstrated on (Conduit, the RealWorld example app).

**On the console**, after the ordinary summary, bounds first:

```
derived denials (run, inside setup group "conduit"):
  bounds:
    regions with no door: Comments, Nav, Pages
    pages with a door that :allowed never mentions (UNMEASURED): none
    …
    Page and control level. It shows what the page offers each user, not what the server would do if asked. It does not yet test whether one user can reach another user's data, and it does not test the API.
  sessions (type · instance · result):
    visitor   web       anonymous browser (0.7 s)
    member    web       logged in by ":member/alice logs in" (1.2 s)
  checks (page/element · subject · expected · seen · verdict), in session order:
    Editor           visitor  :denied/redirect  refused :denied/redirect at 0.0 s, settled 0.6 s → match
    Nav.newArticle   visitor  :denied/absent    absent (on Home, watched 5.0 s after settle) → match (corroborated by member)
    Editor           member   :allowed          let in (landmark) at 0.0 s, settled 0.6 s → match  [proves first]
    …
  summary: page denials demonstrated: 4 of 4; 0 vacuous · control denials demonstrated: 2 of 2 · allowed: 6 of 6 let in; controls shown: 2 of 2
  failed: escalation 0 · broken entitlement 0 · class mismatch 0 · unclassified 0 · logins failed 0
  not measured: unobserved 0 · logins unobserved 0 · aborted 0 · unprovisionable 0
  settle: 500 ms · a refused control is watched 5.0 s after its page settles
```

The headline is two ratios, pages and controls apart. "Demonstrated"
means: the refusal was seen and named, by a browser shown to be logged in
as that type before and after; for a control, some user was also shown
it (enabled, when the refusal is a grayed-out control). Each ratio's
denominator is the plan's count, the same on every run, and so are the
two after them, `allowed` and `controls shown`; checks whose session
never ran are named beside it (`0 of 4; 0 vacuous; 2 unobserved; 2 not
run`, `allowed: 4 of 7 let in; 3 not run`). The three lines after the headline are labeled for what
they list: what failed, what was not measured, the settle time.

Three things a report can say need more room than this page has: a
session lost partway through a run, a grayed-out control that the two
browser backends read differently, and a page that moves on while its
controls are looked for. They are on the details page, under
[How to read the result](derived-denials-details.md#how-to-read-the-result-patterns-and-limits).

**In the `--edn` stream**, the same facts as the console, written as one
record. It is the `:matrix` key on the summary form of the scope the matrix
ran in.

The record keeps three exit codes apart, so you can tell which half of a
run failed. Each answers one question:

- Did my scenarios pass? `:run/scenario-exit-code`, the scenarios alone.
- Did my matrix pass? `[:matrix :result :exit-code]`, the matrix alone.
- Did the run pass? `:run/exit-code`, both combined (the rule is under
  "The exit codes" below).

Every key and value the record may take is documented and held to the code
by a test (`sl agent-doc denials-record`).

**In the HTML report**, a "Derived denials" section: the bounds first,
then a grid of pages and a grid of controls — a row per page, a column per
user type, each cell the word for what was seen (`let in`, `refused ·
redirect`, `shown`, `shown, disabled`, `disabled`, `absent`) colored by
whether that was expected.

**In the JUnit file**, a suite named `derived denials`: one test case per
login and per check; a failing verdict is a `<failure>` typed by the
verdict, a dead app an `<error>`, vacuous and not-reached and
not-corroborated `<skipped>` with the reason; the bounds ride as suite
properties.

## The exit codes

The matrix's own code folds into the run's, worst wins:

| Code | When |
|---|---|
| 2 | a planning error in the file or the glossaries — nothing runs, scenarios included; among them a user type that wears a saved browser profile on an interface whose adapter cannot attach one (an adapter with no browser, such as `:sms-mock`; both browser backends can) |
| 1 | any escalation (a denial expected, let in), broken entitlement (allowed, refused; or a control not shown to its user), class mismatch or unclassified visit; a declared login the app answered and refused |
| 4 | the app never answered: a navigation the browser itself reported as refused, a dead driver (a browser that could not be started included), a login that died the same way — nothing demonstrated, nothing found, counted apart as `unobserved`; or a matrix session the framework's own throw ended |
| 0 | everything else — vacuous matches, controls not reached, absences nobody corroborated and unmeasured pages never move it |

A stopped application is exit 4 and *zero* findings: the checks read
`UNOBSERVED`, the headline says `N unobserved` beside the ratio, and the
JUnit cases are errors, not failures. When the application's backend is
stopped but its frontend still answers, the frontend is an answer: the
route-guard denials it enforces client-side still demonstrate and the login
through it fails — which is not a contradiction of the scope line below
but an instance of it: the matrix shows what the page offers, not what the
server would do.

## Running without the matrix

`sl run --skip-denials` runs the scenarios alone: no check is planned or
run, no browser opens for the matrix, and every surface says `matrix
skipped by filter (--skip-denials)`. Per run, never a config key; a run
narrowed to some features still runs the whole matrix unless the flag is
given. The flag does not skip validation: the expectations file and the
glossaries are still read and checked in full, the proving-page rule
included, and a planning error there stops the run (exit 2) with the flag
as without it.

## What this does and does not show

Declare who may reach each page and control you want to test. ShiftLefter
derives every denial and checks each one in a real browser, as each kind
of user.

A denial counts only when the same browser was shown to be logged in.

Demonstrated on a pre-existing application we did not write (Conduit): 4
page denials and 2 control denials, and a deliberately removed route guard
was caught.

Those numbers come from the Conduit acceptance record
(`shiftlefter-proofs/conduit/runs/2026-11-15-acceptance.md`). These three
sentences are the approved wording, and a test holds this page, the agent
topics and the release notes to them.

Page and control level. It shows what the page offers each user, not what
the server would do if asked. It does not yet test whether one user can
reach another user's data, and it does not test the API.

<!-- claims: may-not-say -->
What it does not show, in plain words:

- **That ShiftLefter "works on real apps" in general.** One pre-existing
  application, Conduit, has been measured, with the numbers above. Every
  other shape has been run only in our own examples and tests.
- **That it finds access-control bugs in general.** The bug it caught on
  Conduit was planted, by removing a route guard. That shows it can catch
  that kind of bug, not that it catches every kind.
- **That it tests authorization.** It never reads your authorization code.
  It checks the result: whether what each user is let into and shown
  matches what you declared. It says nothing about compliance.
- **Shapes Conduit doesn't have.** Conduit has two user types and two ways
  of refusing. Other shapes, such as a refusal shown in place, a forbidden
  page nobody may reach, and three roles, have been run only in our own
  examples and tests, not yet on an application we did not write.

<!-- /claims: may-not-say -->

The matrix does not check for a page that flashes briefly before its
refusal; see
[the details page](derived-denials-details.md#a-page-that-flashes-before-its-refusal).

To test by hand, today, whether one member can touch another member's
object, see
[Testing ownership by hand, today](derived-denials-details.md#testing-ownership-by-hand-today).
