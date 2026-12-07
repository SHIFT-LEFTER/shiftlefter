(ns shiftlefter.webdriver.etaoin.browser
  "Etaoin implementation of IBrowser protocol.

   Wraps an Etaoin driver to provide the standard browser operations
   used by ShiftLefter stepdefs.

   ## Resolved targets ({:q} | {:el})

   Etaoin splits find-and-act into two function families: the query family
   (`click`, `fill`, …) takes a *selector* and finds the element on use, while
   the `-el` family (`click-el`, `fill-el`, …) acts on an *already-located*
   element-id. So each element-taking op here dispatches on the target shape:
   `{:el <id>}` routes to the `-el` form (or an actions/JS workaround where no
   `-el` twin exists — right-click, drag, scroll, select), and `{:q <query>}`
   keeps the original query-family path byte-for-byte. An element handle is an
   opaque etaoin element-id."
  (:require [clojure.string :as str]
            [shiftlefter.browser.identity :as bi]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.browser.prune :as prune]
            [shiftlefter.browser.target :as target]
            [shiftlefter.browser.errors :as errors]
            [shiftlefter.webdriver.etaoin.keys :as et-keys]
            [etaoin.api :as eta]
            [etaoin.keys :as k]))

;; -----------------------------------------------------------------------------
;; Target dispatch helper
;; -----------------------------------------------------------------------------

(defn- no-such-element
  "The absence a WebDriver Find Element answers with, built from a Find
   Elements that found none (sl-lph6): the etaoin `:etaoin/http-error`
   shape with the W3C code `no such element` under `[:response :value
   :error]` — what `errors/webdriver-error-code`, `transient-dom-error?`
   (retryable), identity's absence read and the failure record's sanitizer
   key on — plus the op and the target asked."
  [op t]
  (ex-info (str "no such element: no element matches " (pr-str (:q t)))
           {:type :etaoin/http-error
            :status 404
            :response {:value {:error "no such element"
                               :message (str "no element matches " (pr-str (:q t)))}}
            :op op
            :target t}))

;; -----------------------------------------------------------------------------
;; The frame after a navigation the page caused (sl-scrc)
;; -----------------------------------------------------------------------------

(def ^:private at-top-js
  "Asked only inside a frame, only after an empty find: running ANY script
   is what makes ChromeDriver notice that its frame is gone, and the answer
   says where it is now."
  "return window === window.top;")

(defn- in-frame
  "The record's \"inside a frame\" flag (an atom): set by a frame switch,
   cleared by a main-frame switch, a window switch and `open-to!` (each
   resets the driver to the top). nil on a record built bare: no tracking."
  [browser]
  (:frame browser))

(defn- find-ids
  "Find Elements for `q` from the document, for every document-scope
   lookup of the record (`->el-id`, `element-count`, `query-all`).

   sl-scrc, measured live (ChromeDriver 158): after a navigation the PAGE
   caused from inside a frame (a target=_top link, a submit, a script
   setting top.location), the driver keeps its context on the dead frame
   and Find Elements answers [] — silently, for as long as anyone looks;
   get-url and get-title read the top and do not move it. The first
   command that runs in the frame's script context (Execute Script, Get
   Page Source) or Switch To Parent Frame resets it to the top. A
   navigation the TEST issues (`open-to!`, Navigate To) resets at once.

   So: an answer with ids, or any answer outside a frame, stands, at no
   extra cost. An EMPTY answer inside a frame runs one script,
   `window === window.top`: true means the frame left with a top-level
   navigation and the driver is now at the top — the flag is cleared and
   the find runs once more, and that answer stands; false means the frame
   is live and the empty answer stands. A check that throws (no such
   frame: a frame removed by script) is the driver's answer and
   propagates, never read as absence. The price, accepted: a `should not
   see` waiting inside a live frame pays one script per empty poll.

   Bound, not measured: a navigation of an OUTER frame while inside an
   inner one. The check only asks \"is this the top now\"; landing anywhere
   else leaves the flag set and the empty answer standing, as before."
  [browser q]
  (let [driver (:driver browser)
        ids (eta/query-all driver q)
        flag (in-frame browser)]
    (if (or (seq ids) (not (some-> flag deref)))
      ids
      (if (true? (eta/js-execute driver at-top-js))
        (do (reset! flag false)
            (eta/query-all driver q))
        ids))))

(defn- ->el-id
  "THE one element a single-element op acts on (sl-jmks, ruling A: strict
   everywhere): the handle for `{:el id}`; for `{:q query}` Find Elements
   (one call — W3C Find Element is defined as its first result, so asking
   for all costs no extra round trip) and exactly one id. Two or more is
   the shared refusal `errors/ambiguous-target`, never a silent first
   match. None is the driver-shaped `no such element` (`no-such-element`),
   thrown from that one answer: a second Find Element would be a separate
   look whose answer — the FIRST of whatever rendered in between — would
   reach the op with no count check (sl-lph6). Every retry predicate reads
   it as absence, as before; the step's next poll looks again with Find
   Elements. Every single-element op of the record goes through this;
   `element-count` and `query-all` do not (they want every match). The
   find is `find-ids`'s (sl-scrc)."
  [browser op t]
  (if (:el t)
    (:el t)
    (let [q (:q t)
          ids (find-ids browser q)]
      (case (count ids)
        0 (throw (no-such-element op t))
        1 (first ids)
        (throw (errors/ambiguous-target op t (count ids)))))))

;; -----------------------------------------------------------------------------
;; Emptying a field (sl-cjpk the key-press clear; sl-uxa7 it comes first)
;; -----------------------------------------------------------------------------

(def platform-js
  "The browser's own platform (sl-havq): User-Agent Client Hints first
   (\"macOS\", \"Linux\", \"Windows\"), the older navigator.platform
   (\"MacIntel\", \"Linux x86_64\", \"Win32\") where those are absent."
  (str "var d = navigator.userAgentData;"
       "return (d && d.platform) || navigator.platform || '';"))

(defn- read-select-all-modifier
  "Ask the BROWSER where it runs, with one script: Command on macOS,
   Control anywhere else. Not the driver map — Etaoin keeps only the
   REQUESTED capabilities there, so its platformName is nil on every real
   driver — and not this JVM's OS: a remote driver's browser may be on
   another one (sl-havq). No override and no fallback (the Chair): a read
   that throws is the clear's own error."
  [driver]
  (let [platform (str (eta/js-execute driver platform-js))]
    (if (re-find #"(?i)mac" platform) k/command k/control-left)))

(defn- select-all-modifier
  "The select-all modifier for `browser`: read once per provisioned
   browser (J3 — the cache `make-etaoin-browser` puts on the record, filled
   by the first clear that needs it), or read now for a record built bare.
   Only an ANSWER is kept: a read that threw (an alert open) is that
   clear's error, and the next clear asks again — a `delay` would keep the
   throw for the browser's whole life."
  [browser]
  (if-let [cache (:select-all browser)]
    (or @cache (reset! cache (read-select-all-modifier (:driver browser))))
    (read-select-all-modifier (:driver browser))))

(defn- key-press-clear!
  "Select everything in the FOCUSED field and delete it, with real key
   presses through the W3C actions API: hold the select-all modifier, press
   `a`, release, press Backspace. The page sees trusted `keydown`,
   `beforeinput` and `input` events it cannot tell from a person's, which is
   what a form that keeps its own model (Angular, React, Vue) listens for.
   The caller has focused the field (`clear-plan`)."
  [browser]
  (let [driver (:driver browser)
        mod (select-all-modifier browser)
        keys (-> (eta/make-key-input)
                 (eta/add-key-down mod)
                 (eta/add-key-press "a")
                 (eta/add-key-up mod)
                 (eta/add-key-press k/backspace))]
    (eta/perform-actions driver keys)
    (eta/release-actions driver)))

(def ^:private clear-plan-js
  "Decide, in one script call, how a field is emptied — and focus it when
   the answer is key presses. Returns one of:

     \"empty\"  a text control that already holds nothing: nothing to do
     \"keys\"   a text control a person could type in, now focused
     \"driver\" anything else: leave it to the driver's Element Clear

   A text control is a <textarea>, or an <input> whose type takes typed
   text (text, search, url, tel, email, password, number; no type means
   text). Disabled and read-only controls answer \"driver\", so the driver's
   own refusal is what the author sees. So does a control that would not
   take the focus: key presses go to whatever HAS the focus, and deleting
   some other field's text is the one thing this must never do."
  (str
   "var e = arguments[0];"
   "var tag = (e.tagName || '').toLowerCase();"
   "var type = (e.getAttribute('type') || 'text').toLowerCase();"
   "var texty = tag === 'textarea' ||"
   "  (tag === 'input' && ['text','search','url','tel','email','password','number'].indexOf(type) >= 0);"
   "if (!texty || e.disabled || e.readOnly) { return 'driver'; }"
   ;; a number input holding text that is not a number reads '' while showing it
   "if (e.value === '' && type !== 'number') { return 'empty'; }"
   "e.focus();"
   "var root = e.getRootNode ? e.getRootNode() : document;"
   "return root.activeElement === e ? 'keys' : 'driver';"))

(defn- empty-field!
  "Empty the field `el` the way a person would, so the page hears about it
   (sl-uxa7). Both `clear!` and `fill!` go through here.

   The bare W3C Element Clear empties a field and fires `change` but NO
   `input` event. A form that keeps its own model on `input` never learns
   the field changed, and saves the old value: a `clears` followed by a
   save silently saved what was there before.

   - A text control (see `clear-plan-js`) is emptied with real key presses
     (`key-press-clear!`). If it still holds something afterwards (a page
     that puts its value back, a key handler that swallowed the keys), the
     driver's Element Clear runs as well.
   - Already empty: nothing is done and no event fires, as for a person.
   - Everything else — a date, time, colour or range input, a checkbox, a
     select, editable content, a disabled or read-only control — is
     UNCHANGED: the driver's Element Clear, with the driver's own error
     where it refuses.

   After a key-press clear the focus stays in the field (Element Clear
   blurred it), and `change` fires when the field next loses focus."
  [browser el]
  (case (eta/js-execute (:driver browser) clear-plan-js (eta/el->ref el))
    "empty" nil
    "keys" (do (key-press-clear! browser)
               (when (seq (str (eta/get-element-value-el (:driver browser) el)))
                 (eta/clear-el (:driver browser) el)))
    (eta/clear-el (:driver browser) el)))

;; -----------------------------------------------------------------------------
;; WebDriver element refs (sl-kee)
;; -----------------------------------------------------------------------------

(def ^:private web-element-identifier
  "W3C WebDriver element key (etaoin's own copy is ^:private, hence this
   re-declaration — the ONE place shiftlefter carries that coupling). A DOM
   node returned from `js-execute` carries its element-id under this key;
   reading it back yields exactly the id `query-all` would have produced."
  :element-6066-11e4-a52e-4f735466cecf)

(defn script-result->handles
  "Unwrap DOM elements returned from a `js-execute` script into shiftlefter
   handle maps (`{:el <element-id>}`) — the OUTBOUND twin of etaoin's
   `el->ref` (inbound wraps an id so a script receives a DOM node; etaoin
   exposes no public unwrap for the return direction, its own is private).
   Every fused IBrowser op that returns handles from a script goes through
   here: `query-all-pruned` today, the sl-zi2 whole-walk batch tomorrow.

   Throws structured ex-info {:type :webdriver/not-an-element} when a result
   entry carries no element key — a script returning non-elements is a
   programming error, surfaced loudly (same posture as etaoin's private
   unwrap-webdriver-object)."
  [result]
  (mapv (fn [el-obj]
          (let [id (get el-obj web-element-identifier ::missing)]
            (if (= ::missing id)
              (throw (ex-info "Script result entry is not a DOM element"
                              {:type :webdriver/not-an-element
                               :message "Script result entry is not a DOM element"
                               :entry (pr-str el-obj)}))
              {:el id})))
        result))

;; -----------------------------------------------------------------------------
;; Nearest-enclosing-instance pruning (§8.1, sl-h7h)
;; -----------------------------------------------------------------------------

;; The fused script itself lives in shiftlefter.browser.prune (shared with the
;; Playwright adapter, sl-8c3l): candidates and the boundary SET are found
;; inside the scope with whatever locator kind each was declared with, and a
;; candidate is pruned when its parent walk to the scope passes a boundary
;; element. One js-execute per hop, as before.

;; -----------------------------------------------------------------------------
;; EtaoinBrowser Implementation
;; -----------------------------------------------------------------------------

;; The adapter boundary (sl-u5gg): every IBrowser method body runs inside
;; errors/at-boundary, so no driver-shaped exception (slingshot throw+ map,
;; :driver launch config, chromedriver native frames — or a PlaywrightException
;; with its call log) ever leaves this namespace. The composed error keeps the
;; driver's :type and W3C answer (every predicate downstream still reads them),
;; names the op and the target, and carries the FULL original under :raw.
(defn- xpath-literal
  "`s` as an XPath 1.0 string literal: quoted with whichever quote it
   lacks, else spliced with concat() — no option text can break the query."
  [^String s]
  (cond
    (not (str/includes? s "'")) (str "'" s "'")
    (not (str/includes? s "\"")) (str "\"" s "\"")
    :else (str "concat('" (str/replace s "'" "', \"'\", '") "')")))

;; sl-vjit: an option's state for `select!` — [disabled? multiple?]:
;; disabled when the option, its <optgroup> or its <select> is.
(def ^:private option-state-js
  "const o = arguments[0], s = o.closest('select'), g = o.parentElement;
   return [!!(o.disabled || (g && g.tagName === 'OPTGROUP' && g.disabled) || (s && s.disabled)),
           !!(s && s.multiple)];")

;; sl-vjit: clear a multiple select's selection before the one click.
(def ^:private clear-selection-js
  "for (const o of arguments[0].options) { o.selected = false; }")

(defn option-xpath
  "sl-urgg: the XPath, relative to a <select>, of its options whose label or
   value equals `text`: `@value`, the `label` attribute when the option has
   one, else `normalize-space(.)` (the label the HTML spec gives an option
   without one)."
  [text]
  (let [x (xpath-literal (str text))]
    (str ".//option[@value=" x " or (@label and @label=" x ") or (not(@label) and normalize-space(.)=" x ")]")))

(defmacro ^:private guard
  "`(guard :click! locator body…)` — body under the adapter boundary for `op`
   on `target`."
  [op target & body]
  `(errors/at-boundary ~op ~target (fn [] ~@body)))

;; -----------------------------------------------------------------------------
;; Windows in creation order (sl-zpau, Tower's F1)
;; -----------------------------------------------------------------------------
;;
;; The WebDriver specification promises no order for "Get Window Handles";
;; ChromeDriver reports the session's first window, then the others NEWEST
;; FIRST. Playwright lists pages in creation order. A step whose meaning
;; depends on the backend is what sl-zpau exists to remove, so this adapter
;; reconstructs creation order and `list-windows` hands THAT back: handles
;; are remembered in the order first seen; handles first seen in the same
;; read are appended in the REVERSE of the driver's order (newest first →
;; oldest first), so a burst opened between two reads comes out in creation
;; order too; closed handles are dropped. The very first read seeds the
;; order with the CURRENT window (the session's own) before the rest.

(defn remembered-window-order
  "The remembered order updated by one read: `seen` (handles in creation
   order, as remembered), `reported` (the driver's list), `current` (the
   driver's current handle, nil once it is closed). Returns the new order:
   the remembered handles still reported, in their order, then the handles
   first seen in this read in the reverse of the driver's order — except
   that an EMPTY memory puts `current` first (the first read: the session's
   window), then the rest reversed."
  [seen reported current]
  (let [reported (vec reported)
        present (set reported)
        kept (filterv present seen)
        new (remove (set kept) reported)
        new (if (and (empty? kept) current (present current))
              (cons current (reverse (remove #{current} new)))
              (reverse new))]
    (into kept new)))

(defrecord EtaoinBrowser [driver windows]
  bp/IBrowser

  ;; --- Kernel Operations ---

  (open-to! [this url]
    (guard :open-to! url
      (eta/go driver url)
      ;; Navigate To resets the driver to the top-level context (sl-scrc)
      (some-> (in-frame this) (reset! false))
      this))

  (click! [this locator]
    (guard :click! locator
      (eta/click-el driver (->el-id this :click! locator))
      this))

  (doubleclick! [this locator]
    (guard :doubleclick! locator
      (eta/double-click-el driver (->el-id this :doubleclick! locator))
      this))

  (rightclick! [this locator]
    (guard :rightclick! locator
      ;; No `right-click-on-el` twin — drive the actions API directly
      ;; (mirrors right-click-on, which is move-to-el + RIGHT click).
      (eta/perform-actions driver
                           (-> (eta/make-mouse-input)
                               (eta/add-pointer-click-el (->el-id this :rightclick! locator)
                                                         k/mouse-right)))
      this))

  (move-to! [this locator]
    (guard :move-to! locator
      ;; Use the W3C Actions API to teleport the pointer to the element's
      ;; in-view center point. This fires the full hover/mouseenter event
      ;; chain that pages rely on for menus, tooltips, etc.
      ;;
      ;; (Wired in sl-jsn 2026-05-13. The previous impl was a query-only
      ;; stub that resolved the locator but never moved the cursor.)
      ;; Already el-based — ->el-id handles both {:q} (query) and {:el} (direct).
      (let [el    (->el-id this :move-to! locator)
            mouse (-> (eta/make-mouse-input)
                      (eta/add-pointer-move-to-el el))]
        (eta/perform-actions driver mouse))
      this))

  (drag-to! [this from-locator to-locator]
    (guard :drag-to! from-locator
      ;; No `drag-and-drop-el` twin. Normalize both ends to element-ids and run
      ;; the same actions sequence drag-and-drop uses internally — equivalent for
      ;; {:q}/{:q}, and the only path that works once an end is an {:el} handle.
      (let [el-from (->el-id this :drag-to! from-locator)
            el-to   (->el-id this :drag-to! to-locator)]
        (eta/perform-actions driver
                             (-> (eta/make-mouse-input)
                                 (eta/add-pointer-move-to-el el-from)
                                 (eta/with-pointer-left-btn-down
                                   (eta/add-pointer-move-to-el el-to)))))
      this))

  (fill! [this locator text]
    (guard :fill! locator
      ;; REPLACE (sl-cjpk): empty the field, then Element Send Keys. The
      ;; emptying is `empty-field!` (sl-uxa7): real key presses on a text
      ;; control, so even a fill with an EMPTY text leaves the page having
      ;; heard an `input` event. One find per call: the element id is reused
      ;; throughout.
      (let [el (->el-id this :fill! locator)]
        (empty-field! this el)
        (eta/fill-el driver el text))
      this))

  (type! [this locator text]
    (guard :type! locator
      ;; APPEND (sl-cjpk): Element Send Keys as it is — focus, caret to the end,
      ;; keydown/keyup per character. This is what `fill!` did before sl-cjpk.
      (eta/fill-el driver (->el-id this :type! locator) text)
      this))

  (element-count [this locator]
    (guard :element-count locator
      ;; A located element ({:el}) is exactly one element; otherwise count
      ;; matches. The located one is ASKED (sl-g42r): any element command on
      ;; a node that has left the page is the driver's `stale element
      ;; reference`, so a removed member is never counted as 1.
      (if (:el locator)
        (do (eta/get-element-tag-el driver (:el locator)) 1)
        (count (find-ids this (:q locator))))))

  ;; --- Query Operations ---

  (get-text [this locator]
    (guard :get-text locator
      (eta/get-element-text-el driver (->el-id this :get-text locator))))

  (get-url [_this]
    (guard :get-url nil
      (eta/get-url driver)))

  (get-title [_this]
    (guard :get-title nil
      (eta/get-title driver)))

  (visible? [this locator]
    (guard :visible? locator
      (try
        (eta/displayed-el? driver (->el-id this :visible? locator))
        (catch Exception e
          ;; sl-b2fz: ONLY absence is "not visible" — the driver's own
          ;; `no such element` (the query matched nothing, or the found
          ;; element is not in the page), or a stale answer on a QUERY
          ;; target (what it matched left the page between the find and
          ;; the read: there is nothing to see now). Everything else
          ;; propagates — a transport throw (`:etaoin/http-ex`, the
          ;; witness went dark), any other driver answer, two matches
          ;; (sl-jmks), a closed current window (sl-zpau: the step fails
          ;; loudly and names the way out) — so neither `should not see`
          ;; nor the derived-denials observer can read a failure as absence.
          ;; A FOUND element (`{:el}`) gone stale propagates too (sl-g42r):
          ;; the step looks again at the page as it is.
          (if (or (errors/absent-element-error? e)
                  (and (not (:el locator)) (errors/stale-member-error? e)))
            false
            (throw e))))))

  ;; --- Navigation ---

  (go-back! [this]
    (guard :go-back! nil
      (eta/back driver)
      this))

  (go-forward! [this]
    (guard :go-forward! nil
      (eta/forward driver)
      this))

  (refresh! [this]
    (guard :refresh! nil
      (eta/refresh driver)
      this))

  ;; --- Scrolling ---

  (scroll-to! [this locator]
    (guard :scroll-to! locator
      ;; No `scroll-query-el` twin — scroll the element into view via JS, as
      ;; etaoin's scroll-query does after its own Find Element.
      (eta/js-execute driver "arguments[0].scrollIntoView();"
                      (eta/el->ref (->el-id this :scroll-to! locator)))
      this))

  (scroll-to-position! [this position]
    (guard :scroll-to-position! position
      (case position
        :top (eta/scroll-top driver)
        :bottom (eta/scroll-bottom driver))
      this))

  ;; --- Form Operations ---

  (clear! [this locator]
    (guard :clear! locator
      ;; sl-uxa7: not the bare Element Clear, which fires no `input` event.
      (empty-field! this (->el-id this :clear! locator))
      this))

  (select! [this locator text]
    (guard :select! locator
      ;; No `select-el` twin — mirror etaoin's select: click the <select>,
      ;; then the matching <option> found scoped within it.
      ;; sl-urgg: the option whose LABEL (its label attribute, else its
      ;; whitespace-collapsed text — the HTML option label) or VALUE equals
      ;; `text` exactly, as Playwright's selectOption(String) matches; the
      ;; first in document order. Was etaoin's :fn/has-text, a contains():
      ;; "Red" picked "Dark Red".
      ;;
      ;; sl-vjit: X becomes THE selection, as Playwright's selectOption
      ;; makes it. On a `multiple` select a click TOGGLES, so B, A, B gave
      ;; [B] [A,B] [A]: the selection is cleared first and the option is
      ;; clicked once, and the select itself is never clicked (its centre
      ;; is an option). A disabled option, optgroup or select fails at once
      ;; (it passed, having selected nothing).
      (let [select-el (->el-id this :select! locator)
            option-el (eta/query-from driver select-el {:xpath (option-xpath text)})
            [disabled? multiple?] (eta/js-execute driver option-state-js (eta/el->ref option-el))]
        (when disabled?
          (throw (errors/option-disabled :select! locator text)))
        (if multiple?
          (eta/js-execute driver clear-selection-js (eta/el->ref select-el))
          (eta/click-el driver select-el))
        (eta/click-el driver option-el))
      this))

  (press-key! [this key-str]
    (guard :press-key! key-str
      (eta/fill-active driver (et-keys/->key-str key-str))
      this))

  ;; --- Element Queries ---

  (get-attribute [this locator attribute]
    (guard :get-attribute locator
      (eta/get-element-attr-el driver (->el-id this :get-attribute locator) (keyword attribute))))

  (get-value [this locator]
    (guard :get-value locator
      (eta/get-element-value-el driver (->el-id this :get-value locator))))

  (enabled? [this locator]
    (guard :enabled? locator
      ;; sl-agwn: no catch-all. An ABSENT element is not "disabled" — the
      ;; driver's no-such-element propagates as the transient error it is
      ;; (the step loop's classifier retries it; `should see X disabled` can
      ;; no longer pass vacuously on a missing control). `visible?` keeps its
      ;; false-on-absence: absent is genuinely not visible.
      (eta/enabled-el? driver (->el-id this :enabled? locator))))

  ;; --- Alerts ---

  (accept-alert! [this]
    (guard :accept-alert! nil
      (eta/accept-alert driver)
      this))

  (dismiss-alert! [this]
    (guard :dismiss-alert! nil
      (eta/dismiss-alert driver)
      this))

  (get-alert-text [_this]
    (guard :get-alert-text nil
      (eta/get-alert-text driver)))

  ;; --- Window Management ---

  (maximize-window! [this]
    (guard :maximize-window! nil
      (eta/maximize driver)
      this))

  (set-window-size! [this width height]
    (guard :set-window-size! width
      (eta/set-window-size driver width height)
      this))

  ;; sl-zpau: next is defined once for every backend (protocol.clj
  ;; `next-window-handle`) over the two operations below. Never asks for
  ;; details, so no other window is visited on the way.
  (switch-to-next-window! [this]
    (guard :switch-to-next-window! nil
      (bp/go-to-next-window! this)))

  ;; --- Windows as values (sl-zpau) ---

  (list-windows [this] (bp/list-windows this {}))

  (list-windows [_this {:keys [details?]}]
    (guard :list-windows nil
      ;; The driver's handle list, put into creation order by the memory
      ;; above (`remembered-window-order`). `get-window-handle` answers
      ;; `no such window` once the current window is closed: then no entry
      ;; is current.
      (let [reported (vec (eta/get-window-handles driver))
            current (try (eta/get-window-handle driver)
                         (catch Exception e
                           (if (= "no such window" (errors/webdriver-error-code e)) nil (throw e))))
            handles (swap! windows remembered-window-order reported current)
            entry (fn [h] {:handle h :current? (= h current)})]
        (if-not details?
          (mapv entry handles)
          ;; Address and title are readable only from inside a window:
          ;; visit each (focus moves there; an alert open there is
          ;; dismissed by the driver), then come back to the current one.
          (let [listed (mapv (fn [h]
                               (eta/switch-window driver h)
                               (assoc (entry h) :url (eta/get-url driver) :title (eta/get-title driver)))
                             handles)]
            (when current (eta/switch-window driver current))
            listed)))))

  (switch-to-window! [this handle]
    (guard :switch-to-window! nil
      ;; The driver resets the frame to the top on a window switch.
      (try (eta/switch-window driver handle)
           (catch Exception e
             (if (= "no such window" (errors/webdriver-error-code e))
               (throw (errors/no-such-window :switch-to-window! (count (eta/get-window-handles driver))))
               (throw e))))
      (some-> (in-frame this) (reset! false))
      this))

  ;; sl-9cjbd (the Chair, 12-06): refused by name. A window's address is
  ;; readable only from inside it, so finding one by address means visiting
  ;; every window: focus moves, and the driver dismisses an alert open on a
  ;; visited window. A step must never destroy an alert. Parity: sl-0siy4.
  (switch-to-window-at! [_this rule]
    (guard :switch-to-window-at! nil
      (throw (errors/window-by-address-unsupported :switch-to-window-at! rule))))

  ;; --- Frames ---

  (switch-to-frame! [this locator]
    (guard :switch-to-frame! locator
      (if (:el locator)
        ;; Frame-by-handle is out of scope for 0.4.6 (no etaoin switch-frame-el,
        ;; and no acceptance criterion routes an indexed ref into a frame switch).
        (throw (ex-info "switch-to-frame! does not support {:el} handle targets yet"
                        {:type :browser/handle-target-unsupported
                         :op :switch-to-frame!
                         :location "EtaoinBrowser/switch-to-frame!"}))
        ;; etaoin's switch-frame is Find Element + switch-frame*; the same
        ;; with the strict lookup (sl-jmks).
        (eta/switch-frame* driver (eta/el->ref (->el-id this :switch-to-frame! locator))))
      ;; inside a frame now (a switch made inside one goes one level deeper)
      (some-> (in-frame this) (reset! true))
      this))

  (switch-to-main-frame! [this]
    (guard :switch-to-main-frame! nil
      (eta/switch-frame-top driver)
      (some-> (in-frame this) (reset! false))
      this))

  ;; --- Element Handles & Scoped Find (0.4.6) ---

  (query-all [this scope locator]
    (guard :query-all scope
      (target/check-query-all-args! scope locator)
      (if (and (target/el-target? scope) (prune/xpath-locator? locator))
        ;; sl-gojo (Warden 0.5.8): an XPath inside an element scope keeps
        ;; only elements inside it, whatever its form (`//x`, `(//x)[1]`,
        ;; `../x`) — W3C Find Elements From Element would answer `//x` from
        ;; the whole document. The prune kernel with no boundaries IS that
        ;; in-scope filter; still one round trip.
        (let [[cand bs] (prune/script-args locator [])
              result (eta/js-execute driver prune/etaoin-script (eta/el->ref (:el scope)) cand bs)]
          (if-let [err (prune/error-of result)]
            (throw (prune/locator-invalid err "EtaoinBrowser/query-all"))
            (script-result->handles (prune/nodes-of result))))
        (let [q   (:q locator)
              ids (if (target/el-target? scope)
                    (eta/query-all-from driver (:el scope) q)
                    (find-ids this q))]
          (mapv (fn [id] {:el id}) ids)))))

  (query-all-pruned [this scope locator boundaries]
    (guard :query-all-pruned scope
      (target/check-query-all-args! scope locator)
      (if (prune/blank-boundaries? boundaries)
        ;; No boundaries → native query-all (nothing to prune).
        (bp/query-all this scope locator)
        ;; One js-execute: find candidates + boundary set inside the scope,
        ;; keep the candidates whose parent walk passes no boundary element.
        ;; A selector the browser cannot parse comes back as data and is
        ;; thrown as :browser/locator-invalid (the same shape Playwright throws).
        (let [scope-ref (when (target/el-target? scope) (eta/el->ref (:el scope)))
              [cand bs] (prune/script-args locator boundaries)
              result    (eta/js-execute driver prune/etaoin-script scope-ref cand bs)]
          (if-let [err (prune/error-of result)]
            (throw (prune/locator-invalid err "EtaoinBrowser/query-all-pruned"))
            (script-result->handles (prune/nodes-of result)))))))

  ;; --- Identity Read (0.5.8, sl-37b2) ---

  (computed-identity [this target _declared]
    (guard :computed-identity target
      ;; Two W3C GETs (Get Computed Role / Get Computed Label) on the element
      ;; `->el-id` yields — a `{:q}` is found exactly as every other op finds
      ;; it. Etaoin 1.1.43 wraps neither endpoint; `execute` is its documented
      ;; raw path. Outcomes, the one retry and the reasons live in
      ;; browser.identity (pin g: one clip).
      (bi/etaoin-read
       (fn [] (->el-id this :computed-identity target))
       (fn [el leaf]
         (:value (eta/execute {:driver driver :method :get
                               :path [:session (:session driver) :element el leaf]})))))))

  ;; -----------------------------------------------------------------------------
  ;; Factory
  ;; -----------------------------------------------------------------------------

(defn make-etaoin-browser
  "Create an EtaoinBrowser from an Etaoin driver.

   The driver should already have a session (created via eta/chrome or similar).
   `:frame-unknown?` (sl-scrc, Tower's C1): a session ATTACHED to a browser
   that was already running cannot know which frame it starts in, so the
   frame flag starts set — at the top that costs one script on the first
   empty lookup, which answers true and clears it; a new session starts at
   the top by spec."
  ([etaoin-driver] (make-etaoin-browser etaoin-driver {}))
  ([etaoin-driver {:keys [frame-unknown?]}]
   ;; sl-havq: the select-all modifier, read from the browser once for its
   ;; whole life (on the first clear that needs it; see select-all-modifier).
   ;; sl-scrc: the inside-a-frame flag `find-ids` reads.
   (assoc (->EtaoinBrowser etaoin-driver (atom []))
          :select-all (atom nil)
          :frame (atom (boolean frame-unknown?)))))

(defn etaoin-driver
  "Extract the underlying Etaoin driver from an EtaoinBrowser."
  [browser]
  (:driver browser))
