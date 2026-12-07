(ns shiftlefter.browser.prune
  "Nearest-enclosing-instance pruning, the shared half (§8.1, sl-h7h; the
   boundary-as-a-set-of-elements form, sl-8c3l).

   The rule: a match belongs to its nearest enclosing instance. Resolving an
   element or a collection WITHIN a scope (an instance, or the document) must
   exclude any match that sits inside a NESTED instance of one of the current
   component's declared collections — the quote's author never comes back when
   you ask for the post's author.

   The old implementation needed CSS on both sides (`querySelectorAll` for the
   candidates, `Element.closest()` for the boundary). This one does not: the
   boundary is a SET OF ELEMENTS, found inside the scope with whatever locator
   each collection declared, and a candidate is pruned when the parent walk
   from it up to the scope passes through one of those elements. Same results
   as `closest()` for CSS (\"no boundary ancestor strictly inside the scope\"),
   any locator kind for candidates and boundaries, still ONE round trip per
   hop: `core-js` below is one script that finds candidates, finds the
   boundary set, and filters, on both backends.

   Two locator kinds reach the script: `css` (every CSS-normalizable kind —
   :css :id :tag :class :name :testid — through `locators/locator->css`) and
   `xpath`. Anything else is a loud `:browser/locator-unsupported` here, never
   a silently skipped boundary (Tower pin 2).

   The `//` trap: `document.evaluate(xpath, scope)` with an absolute path
   (`//x`) searches the WHOLE document — the context node anchors only
   relative steps. The script keeps only results inside the scope (and never
   the scope itself), which is exactly what `scope.querySelectorAll` means
   for CSS. Document scope is untouched (everything is inside it). A
   document-positional form like `(//li)[1]` therefore usually matches
   nothing inside an instance — that is XPath's own semantics; write
   `.//li[1]` for \"the first li in this instance\". Since sl-gojo both
   adapters send EVERY XPath inside an element scope through this kernel,
   with no boundaries when the component declares no collections, so the
   fence holds on every path, not only the pruned one.

   A malformed selector (either kind) is caught IN the script and returned as
   data — `{error {kind value message}}` — so both backends surface the same
   `:browser/locator-invalid` (Tower pin 3); the resolver adds the ref and
   def-site.

   The scope never prunes itself (pin 1): boundaries are found INSIDE the
   scope (`n !== scope && scope.contains(n)`), and the walk stops AT the
   scope without testing it or anything above — so same-type recursion (a
   Post whose boundary is \"Post\") and a whole-document XPath boundary never
   put the scope or its ancestors in the set."
  (:require [cheshire.core :as json]
            [clojure.string :as str]
            [shiftlefter.browser.locators :as locators]))

;; -----------------------------------------------------------------------------
;; Locators → script arguments
;; -----------------------------------------------------------------------------

(defn script-locator
  "The `{\"kind\" \"css\"|\"xpath\" \"value\" s}` the fused script takes for a
   resolved `{:q …}` locator. CSS-normalizable kinds become css; :xpath stays.
   Anything else throws `:browser/locator-unsupported` (loud, never skipped)."
  [{q :q :as locator}]
  (cond
    (and (map? q) (:xpath q)) {"kind" "xpath" "value" (:xpath q)}
    :else
    (let [r (locators/locator->css q)]
      (if (:ok r)
        {"kind" "css" "value" (:ok r)}
        (throw (ex-info (str "pruning cannot use this locator (neither CSS-expressible nor XPath): "
                             (pr-str q))
                        {:type :browser/locator-unsupported
                         :locator locator}))))))

(defn xpath-locator?
  "Whether a resolved `{:q …}` locator is an XPath (sl-gojo: inside an
   element scope both adapters run it through the in-scope filter)."
  [{q :q}]
  (boolean (and (map? q) (:xpath q))))

(defn script-args
  "`[candidate-json boundaries-json]` — the two JSON strings both adapters
   hand their script beside the scope. JSON on the wire so the argument shape
   is identical through etaoin's js-execute and Playwright's evaluate."
  [candidate boundaries]
  [(json/generate-string (script-locator candidate))
   (json/generate-string (mapv script-locator boundaries))])

;; -----------------------------------------------------------------------------
;; The script
;; -----------------------------------------------------------------------------

(def core-js
  "The pruning kernel as plain ES5-compatible function declarations (etaoin
   runs it as a function BODY, Playwright inside an arrow function). Defines
   `findIn`, `boundarySet`, `keep`, `prune`:

     prune(scope, candidate, boundaries) → {nodes: [Element…]} | {error: {kind, value, message}}
     keep(element, scope, set)           → boolean (the parent walk)

   `findIn` returns elements only (nodeType 1) so an XPath that selects text or
   attribute nodes cannot leak non-elements into a handle vector."
  (str
   "function findIn(scope, loc) {"
   "  try {"
   "    var out = [];"
   "    if (loc.kind === 'css') {"
   "      var q = scope.querySelectorAll(loc.value);"
   "      for (var i = 0; i < q.length; i++) { out.push(q[i]); }"
   "      return {nodes: out};"
   "    }"
   "    var r = document.evaluate(loc.value, scope, null, XPathResult.ORDERED_NODE_SNAPSHOT_TYPE, null);"
   "    for (var j = 0; j < r.snapshotLength; j++) {"
   "      var n = r.snapshotItem(j);"
   "      if (n && n.nodeType === 1 && n !== scope && scope.contains(n)) { out.push(n); }"
   "    }"
   "    return {nodes: out};"
   "  } catch (e) {"
   "    return {error: {kind: loc.kind, value: loc.value, message: String((e && e.message) || e)}};"
   "  }"
   "}"
   "function boundarySet(scope, boundaries) {"
   "  var set = new Set();"
   "  for (var i = 0; i < boundaries.length; i++) {"
   "    var r = findIn(scope, boundaries[i]);"
   "    if (r.error) { return r; }"
   "    for (var j = 0; j < r.nodes.length; j++) { set.add(r.nodes[j]); }"
   "  }"
   "  return {set: set};"
   "}"
   "function keep(c, scope, set) {"
   "  var p = c.parentElement;"
   "  while (p && p !== scope) { if (set.has(p)) { return false; } p = p.parentElement; }"
   "  return true;"
   "}"
   "function prune(scope, candidate, boundaries) {"
   "  var cands = findIn(scope, candidate);"
   "  if (cands.error) { return cands; }"
   "  if (!boundaries.length) { return {nodes: cands.nodes}; }"
   "  var bs = boundarySet(scope, boundaries);"
   "  if (bs.error) { return bs; }"
   "  var kept = [];"
   "  for (var i = 0; i < cands.nodes.length; i++) {"
   "    if (keep(cands.nodes[i], scope, bs.set)) { kept.push(cands.nodes[i]); }"
   "  }"
   "  return {nodes: kept};"
   "}"))

(def etaoin-script
  "The fused hop for WebDriver `js-execute`: arguments = [scopeEl-or-null,
   candidateJson, boundariesJson]; returns the `prune` result object."
  (str core-js
       "return prune(arguments[0] || document, JSON.parse(arguments[1]), JSON.parse(arguments[2]));"))

(def playwright-prune-script
  "The fused hop for Playwright `evaluateHandle`: one arrow function over
   `args` = [scopeHandle-or-null, candidateJson, boundariesJson]; returns the
   `prune` result object (nodes unpacked by the adapter, error read as JSON)."
  (str "(args) => {" core-js
       ;; sl-g42r: a scope whose node has left the page is not searched — a
       ;; removed subtree still answers querySelectorAll. Said in the same
       ;; call, as an `error` of kind `stale` the adapter turns into its
       ;; named stale-member error. (WebDriver needs no such line: the
       ;; driver refuses a stale element passed as a script argument.)
       "if (args[0] && args[0].isConnected === false) { return {error: {kind: 'stale'}}; }"
       "return prune(args[0] || document, JSON.parse(args[1]), JSON.parse(args[2]));"
       "}"))

(def engine-name
  "The name the pruning selector engine is registered under on a Playwright
   instance (sl-x7rw). A selector `sl-prune=<json>` asks that engine."
  "sl-prune")

(def playwright-engine
  "The pruning kernel as a Playwright SELECTOR ENGINE (sl-x7rw): the source
   of an object with `queryAll(root, body)`, which Playwright calls inside
   the page every time a `sl-prune=…` selector is resolved. `root` is the
   scope (the element the Locator chain has reached, or the document);
   `body` is the JSON `{c: candidate, b: [boundaries]}` that
   `engine-selector` writes. It returns the survivors in document order, so
   \"the feed's own posts\" is ONE Locator and a member is its n-th item,
   pruned afresh at each use.

   A selector the browser cannot parse THROWS here (an engine has no other
   way to say so); the message carries the same `{kind value message}` map
   the other wrappers return. In practice the count call of the same hop
   has already refused such a selector as `:browser/locator-invalid`.

   Registered by the Playwright adapter before launch, under `:members
   :current` (the default) only."
  (str "{"
       "  queryAll(root, body) {" core-js
       "    var a = JSON.parse(body);"
       "    var r = prune(root, a.c, a.b);"
       "    if (r.error) { throw new Error('sl-prune ' + JSON.stringify(r.error)); }"
       "    return r.nodes;"
       "  },"
       "  query(root, body) { var all = this.queryAll(root, body); return all.length ? all[0] : null; }"
       "}"))

(defn engine-selector
  "The selector text for one pruned collection: `sl-prune={\"c\":…,\"b\":[…]}`
   from the two JSON strings of `script-args`. The body is JSON, so a CSS
   value holding Playwright's chaining mark (`>>`) or quotes passes intact."
  [candidate-json boundaries-json]
  (str engine-name "={\"c\":" candidate-json ",\"b\":" boundaries-json "}"))

(def playwright-count-script
  "How many candidates survive, for Playwright's :current hop (sl-x7rw), run on
   the SCOPE Locator (`Locator.evaluate`: the scope element is the first
   argument); args = [candidateJson, boundariesJson]. Returns `{count: n}`
   or the kernel's `{error: …}`. The one browser call of a :current hop."
  (str "(scope, args) => {" core-js
       "var r = prune(scope, JSON.parse(args[0]), JSON.parse(args[1]));"
       "return r.error ? r : {count: r.nodes.length};"
       "}"))

(def playwright-count-script-for-document
  "`playwright-count-script` at document scope (`Page.evaluate` passes only
   the argument)."
  (str "(args) => {" core-js
       "var r = prune(document, JSON.parse(args[0]), JSON.parse(args[1]));"
       "return r.error ? r : {count: r.nodes.length};"
       "}"))

;; -----------------------------------------------------------------------------
;; Script results → errors
;; -----------------------------------------------------------------------------

(defn locator-invalid
  "The ex-info both adapters throw for a script-returned `error` map
   (`{kind value message}`, keys as strings or keywords): the SAME shape on
   both backends — `:type :browser/locator-invalid`, the locator `:kind`
   (:css/:xpath), its `:value`, the browser's `:message` and the adapter
   `:location`. The resolver (browser.intent) catches it and adds the ref,
   the intent and the declaration's def-site."
  [error location]
  (let [kind (keyword (str (or (get error "kind") (:kind error))))
        value (or (get error "value") (:value error))
        message (str (or (get error "message") (:message error)))]
    (ex-info (str "invalid " (name kind) " locator " (pr-str value) " — " message)
             {:type :browser/locator-invalid
              :kind kind
              :value value
              :message message
              :location location})))

(defn error-of
  "The `error` map of a script result — a Clojure map (etaoin decodes JSON
   with keyword keys) or a `java.util.Map` (Playwright's `jsonValue` of a JS
   object), keys keyword or string — or nil."
  [result]
  (when (instance? java.util.Map result)
    (or (get result :error) (get result "error"))))

(defn nodes-of
  "The `nodes` vector of a script result (etaoin's decoded form), or nil."
  [result]
  (when (instance? java.util.Map result)
    (or (get result :nodes) (get result "nodes"))))

(defn blank-boundaries?
  "nil/empty boundaries = nothing to prune: the adapter answers with its plain
   `query-all` (the locator may then be anything `query-all` accepts)."
  [boundaries]
  (or (nil? boundaries)
      (and (sequential? boundaries) (empty? boundaries))
      ;; the pre-sl-8c3l string form, kept readable for a stray caller
      (and (string? boundaries) (str/blank? boundaries))))
