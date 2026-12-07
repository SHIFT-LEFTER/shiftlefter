(ns shiftlefter.browser.protocol
  "Internal browser protocol defining kernel operations.

   All browser-backed stepdefs call these operations via an implementation
   of IBrowser (e.g., Etaoin-backed browser).

   ## Locators

   All locator arguments are **resolved** locators — the output of
   `shiftlefter.browser.locators/resolve-locator`. The minimum shape is:

   ```clj
   {:q {:css \"...\"}}   ; or {:xpath \"...\"}, {:id \"...\"}, etc.
   ```

   ## Kernel Operations (locked for 0.2.x)

   - `open-to!`     — navigate to URL
   - `click!`       — left-click element
   - `doubleclick!` — double-click element
   - `rightclick!`  — right-click (context menu)
   - `move-to!`     — move mouse to element
   - `drag-to!`     — drag from one element to another
   - `fill!`        — REPLACE a field's text with the given value
   - `element-count` — count matching elements

   ## Query Operations (added 0.3.5)

   - `get-text`     — visible text of element
   - `get-url`      — current page URL
   - `get-title`    — current page title
   - `visible?`     — is element displayed?

   ## Navigation (added 0.3.6)

   - `go-back!`     — navigate backward in history
   - `go-forward!`  — navigate forward in history
   - `refresh!`     — reload current page

   ## Scrolling (added 0.3.6)

   - `scroll-to!`         — scroll element into view
   - `scroll-to-position!` — scroll to :top or :bottom

   ## Form Operations (added 0.3.6)

   - `clear!`       — clear input field
   - `select!`      — select dropdown option by visible text
   - `press-key!`   — send key press (W3C key name or single character)

   ## Element Queries (added 0.3.6)

   - `get-attribute` — get element attribute value
   - `get-value`     — get input element value
   - `enabled?`      — is element enabled?

   ## Alerts (added 0.3.6)

   - `accept-alert!`  — accept (OK) alert dialog
   - `dismiss-alert!` — dismiss (Cancel) alert dialog
   - `get-alert-text` — get alert dialog text

   ## Window Management (added 0.3.6)

   - `maximize-window!`      — maximize browser window
   - `set-window-size!`      — set window dimensions
   - `switch-to-next-window!` — switch to next window/tab (built on the two below)
   - `list-windows`          — the windows as opaque handles, in the backend's order (sl-zpau)
   - `switch-to-window!`     — make one of them current; loud when it is gone
   - `switch-to-window-at!`  — make current the one window whose address fits a rule (sl-9cjbd; Playwright only)

   ## Frames (added 0.3.6)

   - `switch-to-frame!`      — switch to iframe (relative to the current frame: nested goes one deeper)
   - `switch-to-main-frame!` — switch back to main page

   ## Element Handles & Scoped Find (added 0.4.6)

   - `query-all` — find ALL elements matching a locator within a scope, returning
     a vector of element-handle targets (document-scoped or element-scoped).

   ### Resolved-target union

   Every element-taking op accepts a **resolved target**, which is now one of:

   ```clj
   {:q  <query>}    ; find-by-query in the current document (the original shape)
   {:el <handle>}   ; act on / scope within an ALREADY-LOCATED element
   ```

   A `<handle>` is **backend-native and opaque to callers** — an etaoin element-id
   under `EtaoinBrowser`, a Playwright `Locator` under `PlaywrightBrowser`. Nothing
   outside the adapter inspects it. A handle is itself a valid target: an element
   located via `query-all` flows straight back into `click!`/`fill!`/`get-text`
   with no re-find. This is the capability nested intent addressing builds on
   (see `_docs/active/intent-addressing-nesting.md` §8) and the mechanism the flat
   resolver uses to index by the Nth *match* (not `:nth-child`).

   ## Typing (added 0.5.8, sl-cjpk)

   - `type!` — APPEND text to a field with one key event per character (the
     typeahead verb). `fill!` is the headline: replace. Both backends agree on
     the resulting value; key-event fidelity differs and is documented on each.

   ## Identity Read (added 0.5.8, sl-37b2)

   - `computed-identity` — the computed accessibility role and accessible
     name of the element a target resolves to, answered as ONE of three
     outcome maps (never a throw for absence or a stale element):

     ```clj
     {:outcome :read :role \"button\" :name \"Place order\"}  ; both read live
     {:outcome :absent}                                       ; matched nothing now
     {:outcome :unverified :reason \"element stale at read time\"}
     ```

     Non-waiting by contract: it answers from the DOM as it is NOW, so a
     caller may place it before an op that itself waits. The resolve path
     calls it once per declared resolution (`shiftlefter.browser.identity`);
     an undeclared element never reaches it.

   ## Return Values

   Mutating ops (`!` suffix) return the browser instance for chaining.
   Query ops (`element-count`, `get-text`, `get-url`, `get-title`, `visible?`,
   `get-attribute`, `get-value`, `enabled?`, `get-alert-text`, `query-all`)
   return their result directly."
  (:require [clojure.string :as str]))

(defprotocol IBrowser
  "Protocol for browser operations.

   Implementations must handle resolved locators (maps with `:q` key).
   All mutating operations should return `this` for chaining."

  ;; --- Kernel Operations (0.2.x) ---

  (open-to! [this url]
    "Navigate browser to the given URL. Returns this.")

  (click! [this locator]
    "Click the element matching locator. Returns this.")

  (doubleclick! [this locator]
    "Double-click the element matching locator. Returns this.")

  (rightclick! [this locator]
    "Right-click the element matching locator. Returns this.")

  (move-to! [this locator]
    "Move mouse to the element matching locator. Returns this.")

  (drag-to! [this from-locator to-locator]
    "Drag from one element to another. Returns this.")

  (fill! [this locator text]
    "REPLACE the text of the input element matching locator with `text`
     (sl-cjpk): whatever the field held is gone, the field holds `text`, and
     at least one input event fired. Playwright: `Locator.fill` (sets the
     value, one input event, no key events). WebDriver: the field is emptied
     as `clear!` empties it (real key presses on a text control, sl-uxa7),
     then Element Send Keys (keydown/keyup per character). Non-typeable inputs
     (date/range/color/file) ride each platform's own fill handling. To add
     to existing text, see `type!`. Returns this.")

  (type! [this locator text]
    "APPEND `text` to the input element matching locator with one key event
     per character (sl-cjpk) — the verb for typeahead, autocomplete and
     masked inputs that react per keystroke. Nothing is cleared; the caret
     goes to the end of the existing text on both backends. WebDriver:
     Element Send Keys (the spec puts the caret at the end). Playwright:
     focus + caret to the end, then `Locator.pressSequentially` with no
     delay (Chromium's focus alone leaves a textarea's caret at the start).
     For plain forms use `fill!`. Returns this.")

  (element-count [this locator]
    "Count elements matching locator. Returns a long.

     Named `element-count` to avoid shadowing `clojure.core/count`.
     Stepdefs may alias this as needed.")

  ;; --- Query Operations (0.3.5) ---

  (get-text [this locator]
    "Return visible text content of element matching locator.
     Use `{:tag :body}` locator for full page visible text.")

  (get-url [this]
    "Return the current page URL as a string.")

  (get-title [this]
    "Return the current page title as a string.")

  (visible? [this locator]
    "Return true if element matching locator is displayed.
     Returns false if element does not exist or is not displayed.")

  ;; --- Navigation (0.3.6) ---

  (go-back! [this]
    "Navigate backward in browser history. Returns this.")

  (go-forward! [this]
    "Navigate forward in browser history. Returns this.")

  (refresh! [this]
    "Reload the current page. Returns this.")

  ;; --- Scrolling (0.3.6) ---

  (scroll-to! [this locator]
    "Scroll the element matching locator into view. Returns this.")

  (scroll-to-position! [this position]
    "Scroll to named position. `position` is :top or :bottom. Returns this.")

  ;; --- Form Operations (0.3.6) ---

  (clear! [this locator]
    "EMPTY the input element matching locator so that the page hears about
     it (sl-uxa7): afterwards the field holds nothing, and a text control
     that held something has fired an `input` event — what a form that keeps
     its own model (Angular, React, Vue) listens for. Playwright:
     `Locator.clear` (a fill with nothing). WebDriver: on a text control (a
     textarea, or an input of type text, search, url, tel, email, password
     or number) real key presses, select-all then Backspace, with the
     driver's Element Clear only if the value survived them; the bare
     Element Clear fires `change` but no `input`, so a clear followed by a
     save used to save the old value. An already empty text control is left
     alone. Every other control (date, time, colour, range, checkbox,
     select, editable content, a disabled or read-only field) is UNCHANGED:
     the driver's Element Clear, and the driver's own error where it
     refuses. After a WebDriver key-press clear the focus stays in the
     field. Returns this.")

  (select! [this locator text]
    "Select option by visible text from dropdown matching locator. Returns this.")

  (press-key! [this key-str]
    "Send a key press to the focused element, or to the page (<body>) when
     nothing is focused, so document-level shortcut handlers fire on both
     backends (sl-oyyy). `key-str` is a W3C KeyboardEvent.key name from the
     closed set (shiftlefter.svo.keys) or a single literal character; each
     backend owns the translation to its vendor's representation (sl-52ly).
     Returns this.")

  ;; --- Element Queries (0.3.6) ---

  (get-attribute [this locator attribute]
    "Return value of `attribute` on element matching locator. Returns string or nil.")

  (get-value [this locator]
    "Return value of input element matching locator. Returns string or nil.")

  (enabled? [this locator]
    "Return true if element matching locator is enabled (not disabled).
     An ABSENT element is neither: both backends throw their not-found
     (W3C `no such element`, retryable) rather than answer false (sl-agwn),
     so a disabled-assertion cannot pass on a control that is not there.")

  ;; --- Alerts (0.3.6) ---

  (accept-alert! [this]
    "Accept (OK) the current alert dialog. Returns this.")

  (dismiss-alert! [this]
    "Dismiss (Cancel) the current alert dialog. Returns this.")

  (get-alert-text [this]
    "Return the text of the current alert dialog.")

  ;; --- Window Management (0.3.6) ---

  (maximize-window! [this]
    "Maximize the current browser window. Returns this.")

  (set-window-size! [this width height]
    "Set the browser window size in pixels. Returns this.")

  (switch-to-next-window! [this]
    "Switch to the next browser window/tab — the entry after the current
     one in `list-windows`' order, wrapping; the FIRST entry when no window
     is current (the current window was closed: this is the recovery, the
     same on both backends). Built on `list-windows` and
     `switch-to-window!` (`go-to-next-window!`), never asking for details.
     Returns this.")

  ;; --- Windows as values (sl-zpau) ---

  (list-windows [this] [this opts]
    "The browser's windows (tabs), one map each, in the order the backend
     reports them: `{:handle <opaque> :current? bool}`. With
     `{:details? true}` each map also carries `:url` and `:title` — asked
     for only on request, because on WebDriver reading another window's
     address means switching to it (focus moves there and back; an alert
     open there is dismissed) and costs a round trip per window.

     The handle is OPAQUE: whatever the backend switches by (WebDriver's
     handle string, Playwright's Page object). Callers pass it back to
     `switch-to-window!` and never read, print or keep it: a handle never
     enters the scenario's bindings, a report or the EDN stream. A window
     that names itself (by its declared region, by a captured name) is a
     later bead's step-level choice over this list.

     Order: WebDriver's specification does not promise creation order
     (ChromeDriver gives it in practice); Playwright's context lists pages
     in creation order. `go-to-next-window!` relies only on the list being
     stable between two calls.")

  (switch-to-window! [this handle]
    "Make the window `handle` (from `list-windows`) current. Resets the
     frame to the top, as WebDriver does. A handle that is not among the
     windows now — closed, or never one of this browser's — fails loudly
     (`:browser/no-such-window`: list the windows and switch to one that
     is open); no silent fallback. Returns this.")

  (switch-to-window-at! [this rule]
    "Make current the ONE open window whose address fits `rule` (sl-9cjbd):
     `{:contains \"text\"}` or `{:matches \"regex source\"}` (searched
     for in the address; `window-rule-fits?`). ONE attempt, no waiting: the
     step polls. No window fits: `:browser/no-window-matches`; several fit:
     `:browser/several-windows-match` — both name the rule and every open
     window's address, and neither changes the current window. Resets the
     frame to the top. Works from a closed current window. Returns this.

     Playwright remembers the rule: once the chosen window has closed, the
     next call looks for a window that fits it again (a window the app
     closed and made again keeps working). WebDriver refuses the method by
     name (`:browser/window-by-address-unsupported`): reading another
     window's address there means visiting it, which moves focus and
     dismisses an alert open on it (parity is sl-0siy4).")

  ;; --- Frames (0.3.6) ---

  (switch-to-frame! [this locator]
    "Switch context to the iframe matching locator. Returns this.")

  (switch-to-main-frame! [this]
    "Switch context back to the main page (top-level frame). Returns this.")

  ;; --- Element Handles & Scoped Find (0.4.6) ---

  (query-all [this scope locator]
    "Find ALL elements matching `locator`, in document order, within `scope`.

     - scope:   `:document` (or nil) — search the whole page / platform top
                container. `{:el <handle>}` — search WITHIN that element
                (element-rooted query).
     - locator: a resolved query target `{:q <query>}` (the thing to match).

     Returns a VECTOR of element-handle targets `[{:el h1} {:el h2} ...]`,
     possibly empty. Each element is itself a valid resolved target — pass it
     straight to any element-taking op with no re-find.

     Backend-neutral: handles never leak a backend type to the caller.
     Point-in-time: resolves against the DOM as it is NOW; no staleness
     guarantee — a consumer over a virtualized/re-rendering feed re-calls and
     dedups (that is the consumer's job, not this method's).")

  (query-all-pruned [this scope locator boundaries]
    "Like `query-all`, but excludes matches whose nearest enclosing INSTANCE
     BOUNDARY lies strictly inside `scope` — the nearest-enclosing-instance
     rule (intent-addressing-nesting.md §8.1, sl-h7h; set form sl-8c3l).

     - scope, locator: as `query-all`; the locator may be ANY kind (CSS
                       family or XPath) — there is no locator rule for
                       pruning.
     - boundaries:     a vector of resolved `{:q …}` locators — the effective
                       instance selectors of the current component's declared
                       collections, any kind. nil or empty means NO pruning:
                       behaves exactly like `query-all`.

     The boundary is a SET OF ELEMENTS, not a selector to match: inside one
     fused script (browser.prune) the adapter finds the candidates inside the
     scope, finds every boundary element inside the scope, and keeps a
     candidate only if the parent walk from it up to the scope passes no
     boundary element. The scope itself is never a boundary and never tested.
     An XPath is evaluated against the scope and its results kept only when
     inside it (the `//` trap). A malformed selector is caught in the script
     and thrown as `:browser/locator-invalid` — the same shape on both
     backends.

     The query and the boundary filter are ONE operation, so a
     hop costs the same single round trip as `query-all` — never query-then-
     filter as two calls. The per-candidate check keeps a candidate when its
     nearest boundary ancestor is absent, is the scope itself, or sits above
     the scope; it prunes one that sits strictly between the candidate and the
     scope (that match belongs to the nested instance).

     When pruning is active the locator must be CSS-expressible (it drives
     `querySelectorAll`); a non-CSS locator under a non-blank boundary is a
     loud error, never a silent miss.

     Returns a VECTOR of element-handle targets `[{:el h} …]`, as `query-all`.")

  ;; --- Identity Read (0.5.8, sl-37b2) ---

  (computed-identity [this target declared]
    "The computed accessibility ROLE and accessible NAME of the element
     `target` (`{:q}` or `{:el}`) resolves to right now — the browser's own
     accname computation, never a script of ours.

     `declared` is the glossary's `{:role :name}` (either key may be absent).
     A backend MAY use it to confirm cheaply through its own role engine and
     answer `{:outcome :read}` with the declared values when the engine
     confirms them; it must read the real pair whenever they differ.

     Returns exactly one of:
     - `{:outcome :read :role <string> :name <string>}` — both values read
       from a live element (raw: the caller folds `generic`/`none`/`image`
       and whitespace).
     - `{:outcome :absent}` — the target matches nothing at this instant.
     - `{:outcome :unverified :reason <string>}` — the read could not be
       completed (a stale element or driver error that survived the
       backend's ONE re-find-and-retry; a bounded snapshot timeout). Never
       a throw for these; a dead session may still throw as any op would.

     NON-WAITING: answers from the DOM as it is now. No element wait, no
     auto-retry beyond the one retry above."))

;; -----------------------------------------------------------------------------
;; Per-op deadline (sl-k22l)
;; -----------------------------------------------------------------------------

(def ^:dynamic *op-timeout-ms*
  "The budget, in ms, an adapter may spend inside ONE protocol call before it
   gives up — bound by the step layer around every oracle attempt (to the
   step's REMAINING deadline, floored) and every action's single attempt (to
   the step's resolved deadline). Root value nil = the adapter's own default.
   An adapter whose driver auto-waits (Playwright's Locator calls) passes it
   as that call's timeout, so the driver's wait is the step's poll and never
   outlives the step's deadline; an adapter whose driver answers at once
   (WebDriver/etaoin) ignores it — the step loop already polls. Read at call
   time on the calling thread: the step layer binds it inside the step, so
   no executor hop sits between the binding and the read."
  nil)

;; -----------------------------------------------------------------------------
;; Windows as values (sl-zpau): the one definition of "next"
;; -----------------------------------------------------------------------------

(defn next-window-handle
  "The handle `switch-to-next-window!` goes to, from a `list-windows`
   result: the entry after the current one in the list's order, wrapping;
   the FIRST entry when no entry is current (the current window is closed
   — the recovery, the same on both backends); nil for an empty list."
  [windows]
  (let [v (vec windows)
        i (first (keep-indexed (fn [i w] (when (:current? w) i)) v))]
    (cond
      (empty? v) nil
      (nil? i) (:handle (first v))
      :else (:handle (nth v (mod (inc i) (count v)))))))

(defn go-to-next-window!
  "`switch-to-next-window!` for any backend: list (no details), pick with
   `next-window-handle`, switch. Returns `browser`."
  [browser]
  (when-let [h (next-window-handle (list-windows browser))]
    (switch-to-window! browser h))
  browser)

;; -----------------------------------------------------------------------------
;; A window named by its address (sl-9cjbd)
;; -----------------------------------------------------------------------------

(defn window-rule-fits?
  "Does `address` fit the window rule? `{:contains text}`: the address
   contains `text`. `{:matches source}`: the regex `source` is found
   somewhere in the address (anchor it with ^ and $ for the whole)."
  [rule address]
  (let [address (str address)]
    (cond
      (contains? rule :contains) (str/includes? address (str (:contains rule)))
      (contains? rule :matches) (some? (re-find (re-pattern (:matches rule)) address))
      :else false)))

(defn addresses-fitting
  "The addresses among `addresses` that fit `rule`, in order."
  [rule addresses]
  (filterv #(window-rule-fits? rule %) addresses))

(defn guess-refusal
  "Would running on \"the\" window be a guess? Given the addresses of the
   open windows when none has been chosen: nil for zero or one (nothing to
   guess), else `{:open n :addresses [...]}` — what a refusal says. Pure,
   so whoever must decide which window a thing lives in can ask it (the
   Playwright adapter's `current-page` on an attached app; later, a
   region's location)."
  [addresses]
  (let [addresses (vec addresses)]
    (when (> (count addresses) 1)
      {:open (count addresses) :addresses addresses})))
