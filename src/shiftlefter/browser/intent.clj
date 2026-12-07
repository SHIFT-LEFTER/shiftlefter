(ns shiftlefter.browser.intent
  "Browser-aware resolution of an intent reference to a concrete IBrowser target.

   This is the seam where intent addressing meets the live DOM — and the ONLY
   layer that understands nesting and indexing (design §1). A reference is walked
   segment by segment, scoping each hop within the previous element handle:

   - **Flat, non-indexed** (`Login.submit`, document scope) → a pure query target
     `{:q <binding>}`, no browser call — exactly the sl-nrv behavior.
   - **Indexed** (`Login.submit[2]`, `[-1]`, `[*]`) → resolved against the live
     page: `IBrowser/query-all` returns ALL matches, then `apply-index` takes the
     Nth — which is also the fix for the flat `:nth-child` bug.
   - **Nested** (`Bookmarks.tweet[2].quoted.author`) → a recursive scoped walk
     (design §8): resolve the top intent's root scope, find each collection's
     instances within the current scope (by the parent's `:selector`, else the
     referenced component's `:root`), pick the indexed/sole instance, descend, and
     finally find the element within the innermost instance.

   Returns one of:
   - `{:q <query>}`        — flat, non-indexed, document-scoped (pure path)
   - `{:el <handle>}`      — a single located element
   - `[{:el …} …]`         — a `[*]` address: the SET of every match of the rest
                             of the address in every instance, flattened in page
                             order (sl-3hdd/sl-ww3a; see `fan-out`)
   - `{:errors [ … ]}`     — parse failure, unknown segment, missing anchor, a
                             HARD index error (`[0]`/out-of-range), an ambiguous
                             root or collection (several where one is meant —
                             sl-xcrv), an empty collection, etc. Always loud, never a silent nil.

   Point-in-time: resolves against the DOM as it is NOW. Staleness across
   re-renders / virtualized scroll is the consumer's problem (design §8), never
   this resolver's.

   Pure-resolution callers that only need existence (e.g. SVO validation) keep
   using `shiftlefter.intent.resolve` directly; this namespace is for the browser
   step path that must act on the actual element."
  (:require [clojure.string :as str]
            [shiftlefter.intent.resolve :as ir]
            [shiftlefter.intent.loader :as loader]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.browser.locators :as locators]))

(defn- error
  [type message data]
  {:errors [{:type type :message message :data data}]})

(defn- errors?
  "True if `x` is an `{:errors […]}` failure value."
  [x]
  (and (map? x) (contains? x :errors)))

(defn- apply-index
  "Pick the target(s) named by `index` from the vector of `{:el}` `matches`.
   1-based positive, negative-from-end, `:all` → whole vector. Out-of-range and
   `[0]` are HARD errors (never a silent nil), per design §5."
  [matches index ref-str]
  (let [n (count matches)]
    (cond
      (= :all index) matches

      (zero? index)
      (error :intent/zero-index
             (str ref-str ": index [0] is invalid — intent indices are 1-based")
             {:ref ref-str :index 0})

      :else
      (let [i (if (pos? index) (dec index) (+ n index))]
        (if (and (>= i 0) (< i n))
          (nth matches i)
          (error :intent/index-out-of-range
                 (format "%s: index %d is out of range — %d match%s found"
                         ref-str index n (if (= 1 n) "" "es"))
                 {:ref ref-str :index index :count n}))))))

;; -----------------------------------------------------------------------------
;; Locator helpers
;; -----------------------------------------------------------------------------

(defn- located-root
  "The per-interface locator map of `root` if it concretely self-locates (not
   the :unrooted sentinel, not nil); else nil."
  [root]
  (when (and (map? root) (seq root)) root))

(defn- anchor-query
  "Resolve the query that locates a collection's instances for `interface`:
   the collection's own `:selector` if present, else the referenced component's
   `:root`. Returns a `{:q …}` target or an `{:errors …}` failure."
  [intents coll interface ref-str coll-name]
  (let [selector (get-in coll [:selector interface])
        comp-root (located-root (loader/get-root intents (:intent coll)))
        locator (or selector (get comp-root interface))]
    (if (nil? locator)
      (error :intent/no-anchor-for-interface
             (str ref-str ": collection '" coll-name "' has no :selector and its "
                  "component '" (:intent coll) "' has no :root binding for "
                  (name interface))
             {:ref ref-str :collection coll-name :interface interface})
      (locators/resolve-locator locator))))

;; -----------------------------------------------------------------------------
;; Collection hop — pick the indexed / sole instance within `scope`
;; -----------------------------------------------------------------------------

(defn- sole-instance
  "A no-index collection hop yields exactly one instance. Empty → loud error;
   more than one → `:intent/ambiguous-collection`, whatever the cardinality
   (sl-xcrv, Chair 11-25, superseding sl-ynav): `:cardinality :many` says
   index it, `:cardinality :one` says the page broke the declaration. Never a
   silent first."
  [instances coll ref-str coll-name]
  (let [n (count instances)
        cardinality (get coll :cardinality :many)]
    (cond
      (zero? n)
      (error :intent/empty-collection
             (str ref-str ": collection '" coll-name "' matched no instances")
             {:ref ref-str :collection coll-name})

      (and (> n 1) (= :one cardinality))
      (error :intent/ambiguous-collection
             (str ref-str ": collection '" coll-name "' is declared :cardinality :one but matched "
                  n " instances — index it ([n]), or tighten the collection's :selector "
                  "(or its component's :root) until it finds one")
             {:ref ref-str :collection coll-name :count n :cardinality :one})

      (> n 1)
      (error :intent/ambiguous-collection
             (str ref-str ": collection '" coll-name "' matched " n
                  " instances but no index was given — add [n] or [*]")
             {:ref ref-str :collection coll-name :count n :cardinality :many})

      :else (first instances))))

(declare pruned-query)

(defn- collection-instances
  "Find a collection's instances within `scope` for `interface`, excluding any
   match inside a nested instance boundary (§8.1, via `boundaries` — the set
   of the PARENT component's declared collection selectors, any locator kind).
   Returns the vector of `{:el}` matches, or an `{:errors …}` failure if the
   anchor can't be resolved or the browser cannot parse a selector."
  [browser intents cur coll interface scope ref-str coll-name boundaries]
  (let [anchor (anchor-query intents coll interface ref-str coll-name)]
    (cond
      (errors? anchor) anchor
      (locators/errors anchor) {:errors (locators/errors anchor)}
      :else (pruned-query browser intents cur :collection coll-name
                          scope anchor boundaries ref-str))))

;; -----------------------------------------------------------------------------
;; Element hop — the terminal element within `scope`
;; -----------------------------------------------------------------------------

(defn- pruned-query
  "`bp/query-all-pruned` with the one failure it can throw turned back into
   this namespace's `{:errors …}` value: a selector the browser could not parse
   (`:browser/locator-invalid`, caught in the adapters' script and thrown with
   the same shape on both backends — sl-8c3l pin 3) becomes
   `:intent/locator-invalid` carrying the ref, the intent, the part (`:element`
   or `:collection`) whose declaration is suspect and that declaration's
   def-site, so the author is sent to the line. Which declaration: the
   candidate's when the failing value is the candidate's own locator, else one
   of the intent's collection boundaries (the intent's def-site)."
  [browser intents cur part-key part-name scope locator boundaries ref-str]
  (try
    (bp/query-all-pruned browser scope locator boundaries)
    (catch clojure.lang.ExceptionInfo e
      (let [d (ex-data e)]
        (if (= :browser/locator-invalid (:type d))
          (let [candidate? (= (:value d) (-> locator :q vals first))
                site (if (and candidate? (= :element part-key))
                       (loader/element-def-site intents cur part-name)
                       (when-let [s (get-in intents [:def-sites cur])]
                         (cond-> {:file (:file s)}
                           (:line s) (assoc :line (:line s)))))]
            (error :intent/locator-invalid
                   (str ref-str ": " (if candidate?
                                       (str (name part-key) " '" part-name "'")
                                       (str "an instance boundary of intent '" cur "'"))
                        " has a " (name (:kind d)) " locator the browser cannot parse — "
                        (pr-str (:value d)) ": " (:message d)
                        (when site (str " (" (:file site)
                                        (when (:line site) (str ":" (:line site))) ")")))
                   (cond-> {:ref ref-str :intent cur part-key part-name
                            :kind (:kind d) :value (:value d) :browser-message (:message d)}
                     site (assoc :def-site site))))
          ;; sl-nldc: a locator kind the pruning script cannot take. The
          ;; loader refuses it at load; this is the same answer, with the
          ;; ref and the def-site, for an intents map the loader never saw.
          (if (= :browser/locator-unsupported (:type d))
            (let [site (when (= :element part-key) (loader/element-def-site intents cur part-name))]
              (error :intent/element-locator-unsupported
                     (str ref-str ": " (name part-key) " '" part-name "' of intent '" cur
                          "' has a locator the pruning script cannot take (neither CSS-expressible"
                          " nor XPath): " (pr-str (:q locator))
                          (when site (str " (" (:file site)
                                          (when (:line site) (str ":" (:line site))) ")")))
                     (cond-> {:ref ref-str :intent cur part-key part-name :locator locator}
                       site (assoc :def-site site))))
            (throw e)))))))

(defn- element-target
  "Resolve the terminal element `name` of intent `cur` within `scope` for
   `interface`, honoring `index`, excluding matches inside nested instance
   boundaries (§8.1, via `boundaries` — the set of `cur`'s declared
   collection selectors, any locator kind — sl-8c3l).

   Backward-compat (sl-nrv): document scope + no index AND no boundaries →
   a pure `{:q binding}` with NO browser call. A non-empty boundary set forces
   the query path even at document scope, so a polluting nested match is
   pruned rather than silently returned as the first hit. Otherwise find all
   matches within `scope` and take the Nth (`index`), the sole match (no
   index; empty/ambiguous are loud errors), or — `all?` (the count frames,
   F13) — the whole vector, empty included."
  [browser intents cur name index scope interface ref-str boundaries all?]
  (let [binding-result (loader/get-binding intents cur name interface)]
    (cond
      (:error binding-result)
      {:errors [(:error binding-result)]}

      ;; sl-b6dg: a shape-only element (empty binding) cannot be found.
      (= {} (:ok binding-result))
      (let [e (ir/shape-only-element-error cur name interface)
            site (loader/element-def-site intents cur name)]
        (error :intent/shape-only-element
               (str ref-str ": " (:message e)
                    (when site (str " (" (:file site) (when (:line site) (str ":" (:line site))) ")")))
               (cond-> {:ref ref-str :intent cur :element name :interface interface}
                 site (assoc :def-site site))))

      :else
      (let [resolved (locators/resolve-locator (:ok binding-result))]
        (cond
          (locators/errors resolved) {:errors (locators/errors resolved)}

          ;; Pure flat path: whole-document, non-indexed, AND nothing to prune.
          (and (= :document scope) (nil? index) (empty? boundaries)) resolved

          :else
          (let [matches (pruned-query browser intents cur :element name
                                      scope resolved boundaries ref-str)]
            (cond
              (errors? matches) matches

              (and all? (nil? index)) matches

              (nil? index)
              (let [n (count matches)]
                (cond
                  (zero? n)
                  (error :intent/element-not-found
                         (str ref-str ": element '" name "' matched no elements")
                         {:ref ref-str :element name})
                  (> n 1)
                  (error :intent/ambiguous-element
                         (str ref-str ": element '" name "' matched " n
                              " elements but no index was given — add [n]")
                         {:ref ref-str :element name :count n})
                  :else (first matches)))

              :else (apply-index matches index ref-str))))))))

;; -----------------------------------------------------------------------------
;; The walk
;; -----------------------------------------------------------------------------

(declare walk)

(def absence-types
  "The resolver's ways of saying 'not on the page (yet)' (sl-k22l): an index
   past the matches, an element that matched nothing inside its scope — the
   §8.1 boundary query at document scope or a collection instance — an
   un-indexed hop over an empty collection, an intent whose :root is not
   rendered. Each is the scoped twin of the adapter's no-such-element on a
   plain `{:q}`. Every other error type is a REFERENCE that cannot be read
   (an unknown segment, a bad locator, no anchor here), never absence.
   `:intent/ambiguous-*` is NOT here: two matches is a glossary bug, never a
   not-yet — for an intent's :root and a collection hop (sl-xcrv), and,
   since sl-jmks (ruling A, no retry, Tower 2026-11-19), on the flat path too, where the adapters refuse two
   matches. Readers: the step oracles (stepdefs/browser.clj) and the
   derived-denials observer (sl-b2fz)."
  #{:intent/index-out-of-range
    :intent/element-not-found
    :intent/empty-collection
    :intent/root-not-found})

(defn- absence-only?
  "True if `x` is an `{:errors …}` failure every one of whose types is an
   `absence-types` absence — the hop found nothing there, not a reference
   that cannot be read."
  [x]
  (and (errors? x)
       (seq (:errors x))
       (every? #(absence-types (:type %)) (:errors x))))

(defn- fan-out
  "Map the remaining `segs` over each instance of a `[*]` collection hop,
   threading the referenced component as the current intent.

   A `[*]` address names a SET (sl-3hdd, sl-ww3a): every match of the rest of
   the address in every instance, flattened in page order — instance order,
   then match order inside the instance. So each sub-walk reads its terminal
   with `:terminal-all? true` (a bare terminal takes every match there: an
   instance holds 0, 1 or n, never an ambiguity), an instance whose walk finds
   nothing (`absence-only?` — an index past its matches, an empty collection)
   contributes nothing, and a REFERENCE error in any instance (an ambiguous
   un-indexed hop, an unknown segment, a bad locator) is the whole address's
   result, never dropped. Single-[*] guarantees no nested fan-out."
  [browser intents segs component instances interface ref-str opts]
  (let [sub-opts (assoc opts :terminal-all? true)
        results (mapv #(walk browser intents segs component % interface ref-str sub-opts)
                      instances)]
    (or (first (filter #(and (errors? %) (not (absence-only? %))) results))
        (into [] (mapcat #(cond (errors? %) []
                                (vector? %) %
                                :else [%]))
              results))))

(defn- walk
  "Resolve `segs` (remaining path segments) of intent `cur`, scoped within
   `scope` (a single `:document` or `{:el}`), for `interface`. Returns a resolved
   target, a `[*]` vector, or an `{:errors …}` failure. `ref-str` is the original
   address, for error messages. `opts` — `{:terminal-all? true}` reads a
   TERMINAL segment with no index as `[*]` (the count frames, F13 / sl-8c3l):
   a collection yields its instance vector (empty included), an element every
   pruned match."
  [browser intents segs cur scope interface ref-str opts]
  (let [{nm :name index :index} (first segs)
        rest-segs (next segs)
        terminal? (nil? rest-segs)
        all? (boolean (and terminal? (nil? index) (:terminal-all? opts)))
        coll (loader/get-collection intents cur nm)
        ;; §8.1: the boundary set for resolving WITHIN an instance of `cur` is
        ;; the set of `cur`'s declared collection selectors (any kind). Used at
        ;; both the collection-instances and element sites below.
        boundaries (loader/get-boundaries intents cur interface)]
    (cond
      ;; ---- Collection hop -------------------------------------------------
      coll
      (let [instances (collection-instances browser intents cur coll interface
                                            scope ref-str nm boundaries)]
        (cond
          (errors? instances) instances

          ;; [*] — the whole collection. Terminal → the instance vector itself;
          ;; otherwise fan the remaining hops out over each instance.
          (= :all index)
          (if terminal?
            instances
            (fan-out browser intents rest-segs (:intent coll) instances
                     interface ref-str opts))

          ;; count mode: a terminal bare collection is its whole vector.
          all? instances

          :else
          (let [chosen (if index
                         (apply-index instances index ref-str)
                         (sole-instance instances coll ref-str nm))]
            (cond
              (errors? chosen) chosen
              terminal? chosen
              :else (walk browser intents rest-segs (:intent coll) chosen
                          interface ref-str opts)))))

      ;; ---- Element hop (terminal) ----------------------------------------
      (loader/known-element? intents cur nm)
      (if terminal?
        (element-target browser intents cur nm index scope interface ref-str boundaries all?)
        (error :intent/non-terminal-element
               (str ref-str ": '" nm "' is an element in intent '" cur
                    "' and cannot have children")
               {:ref ref-str :segment nm :intent cur}))

      ;; ---- Unknown segment ------------------------------------------------
      :else
      (error :intent/unknown-segment
             (str ref-str ": unknown segment '" nm "' in intent '" cur "'")
             {:ref ref-str :segment nm :intent cur}))))

(defn- ambiguous-root
  "Two or more matches for an intent's own :root (sl-xcrv, Chair 11-25,
   superseding sl-ynav's first-root reading): a loud reference error naming
   the count and the ways out, never a silent first. The ways out in the
   Chair's order (Tower 11-25 09:19): different things that share a
   selector are different intents, each with a root that finds only it;
   only instances of the same thing are a collection, indexed. Even against an app you
   cannot change there is always a way to force the position, and the index
   grammar is it (XPath as the last resort)."
  [intents intent ref-str n]
  (let [coll-example (str (str/lower-case (subs intent 0 1)) (subs intent 1))
        site (when-let [s (get-in intents [:def-sites intent])]
               (cond-> {:file (:file s)} (:line s) (assoc :line (:line s))))]
    (error :intent/ambiguous-root
           (str ref-str ": intent '" intent "' :root matched " n
                " elements — a root must find one. If these are different things, give"
                " each its own intent with a root that matches only it: a tighter selector,"
                " or one anchored inside a parent (header .cart vs main .cart), an XPath"
                " such as (//…)[2] as the last resort. If they are instances of the same"
                " thing, make '" intent "' a collection of a parent intent and index it"
                " (Page." coll-example "[2]…)"
                (when site (str " (" (:file site) (when (:line site) (str ":" (:line site))) ")")))
           (cond-> {:ref ref-str :intent intent :count n}
             site (assoc :def-site site)))))

(defn- root-scope
  "The starting scope for `intent`: if it declares a concrete :root, THE
   element matching that root in the document; else `:document`. Returns a
   scope (`:document` or `{:el}`) or an `{:errors …}` failure: the root
   matched nothing (`:intent/root-not-found`, an absence) or several
   (`:intent/ambiguous-root`, a reference error — sl-xcrv)."
  [browser intents intent interface ref-str]
  (let [root (located-root (loader/get-root intents intent))
        locator (get root interface)]
    (if (nil? locator)
      :document
      (let [resolved (locators/resolve-locator locator)]
        (if (locators/errors resolved)
          {:errors (locators/errors resolved)}
          (let [matches (bp/query-all browser :document resolved)
                n (count matches)]
            (cond
              (= 1 n) (first matches)
              (zero? n) (error :intent/root-not-found
                               (str ref-str ": intent '" intent "' root matched no element")
                               {:ref ref-str :intent intent})
              :else (ambiguous-root intents intent ref-str n))))))))

(defn resolve-target
  "Resolve an intent reference string to a concrete IBrowser target using the
   live `browser`. See the namespace docstring for the full return contract.

   `intents` is the loaded map from `loader/load-all-intents` — a `:regions`-less
   map (flat-only) degrades to flat behavior, so legacy callers are unaffected.

   `opts` (sl-8c3l, F13): `{:terminal-all? true}` makes a terminal segment
   with no index mean `[*]` — the count frames count what the address
   matches, so `should see 3 Home.previewCards elements` needs no `[*]`. Every
   other caller keeps the single-target reading, where ambiguity is loud."
  ([browser intents ref-str interface]
   (resolve-target browser intents ref-str interface {}))
  ([browser intents ref-str interface opts]
   (let [parsed (ir/parse-intent-ref ref-str)]
     (if (:error parsed)
       {:errors [(:error parsed)]}
       (let [{:keys [intent path]} (:ok parsed)
             scope (root-scope browser intents intent interface ref-str)]
         (if (errors? scope)
           scope
           (walk browser intents path intent scope interface ref-str opts)))))))
