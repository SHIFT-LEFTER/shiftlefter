(ns shiftlefter.intent.resolve
  "Intent reference parsing and resolution for ShiftLefter.

   ## Intent Reference Syntax

   ```
   Login.submit                       ;; flat reference (one segment)
   Login.submit[1]                    ;; 1-indexed (first element)
   Login.submit[-1]                   ;; negative index (last element)
   Login.submit[*]                    ;; wildcard (the whole collection)
   Bookmarks.tweet[2].quoted.author   ;; NESTED reference (collection hops + element)
   ```

   A reference is an **intent** followed by one-or-more `.name[idx]?` **segments**.
   Any segment may carry an index (`[n]`, `[-n]`, `[*]`). The last segment is
   normally the element; earlier segments are collection hops — but which is which
   is decided by the *resolver* against the loaded schema, not by syntax. The
   parser just produces a flat `:path`. At most one `[*]` per address (single-`[*]`
   MVP boundary — see `_docs/active/intent-addressing-nesting.md` §11).

   Depth (sl-w4eq, 2026-10-22): two collection levels with indexes and
   post-index elements (`UserManagement.accounts[-1].logins[-1].ip`) are the
   promised contract — asserted in the unit suite and by the locator
   playground's self-check on both browser backends. Deeper addresses resolve
   by the same walk (no cap, no warning) but are incidental: unpromised,
   unblocked, unasserted.

   ## Naming Conventions

   - Intent names: PascalCase (starts with uppercase)
   - Segment names: lowercase (can include hyphens, underscores, digits)

   ## Usage

   ```clojure
   (parse-intent-ref \"Login.submit\")
   ;; => {:ok {:intent \"Login\"
   ;;          :path [{:name \"submit\" :index nil}]
   ;;          :raw \"Login.submit\"}}

   (parse-intent-ref \"Bookmarks.tweet[2].author\")
   ;; => {:ok {:intent \"Bookmarks\"
   ;;          :path [{:name \"tweet\" :index 2} {:name \"author\" :index nil}]
   ;;          :raw \"Bookmarks.tweet[2].author\"}}

   (parse-intent-ref \"invalid\")
   ;; => {:error {:type :intent/invalid-reference ...}}
   ```"
  (:require [shiftlefter.browser.url-match :as url-match]
            [shiftlefter.intent.loader :as loader]
            [clojure.spec.alpha :as s]
            [clojure.string :as str]))

;; -----------------------------------------------------------------------------
;; Specs — parsed-reference shape (boundary between parser and resolver)
;; -----------------------------------------------------------------------------

(s/def ::intent string?)
(s/def ::raw string?)
(s/def :segment/name string?)
;; An index is absent (nil), an integer (positive/negative), or :all (a `[*]`).
(s/def :segment/index (s/nilable (s/or :int int? :all #{:all})))
(s/def ::segment (s/keys :req-un [:segment/name :segment/index]))
(s/def ::path (s/coll-of ::segment :kind vector? :min-count 1))
(s/def ::parsed-ref (s/keys :req-un [::intent ::path ::raw]))

;; -----------------------------------------------------------------------------
;; Parsing
;; -----------------------------------------------------------------------------

(def ^:private intent-name-pattern
  "Regex for the leading intent name: PascalCase."
  #"^[A-Z][A-Za-z0-9_-]*$")

(def ^:private segment-pattern
  "Regex for one `name[idx]?` segment.
   Groups: 1=segment-name (lowercase first letter; kebab or lowerCamel —
   the loader's element-name charset, sl-ectw), 2=index (optional: -?\\d+
   or *)."
  #"^([a-z][A-Za-z0-9_-]*)(?:\[(-?\d+|\*)\])?$")

(defn- invalid-ref
  "Build the standard parse-failure result for `ref-str`."
  [ref-str]
  {:error {:type :intent/invalid-reference
           :message (str "Invalid intent reference: \"" ref-str
                         "\". Expected format: Intent.element, Intent.element[n], "
                         "or a nested address like Intent.collection[n].element")
           :input ref-str}})

(def ^:private overflow
  "The index of a segment whose `[n]` does not fit a long (sl-nemg b,
   Astra's sl-r4eg): never read as no index."
  ::overflow)

(defn- parse-index
  "Parse an index capture string into nil | int | :all, or `overflow` when
   the digits do not fit a long — `parse-long` answers nil there, which is
   exactly the value an OMITTED index has, so `Page.row[99999999999999999999]`
   used to read as `Page.row` and a count took the whole collection."
  [index-str]
  (cond
    (nil? index-str) nil
    (= "*" index-str) :all
    :else (or (parse-long index-str) overflow)))

(defn- parse-segment
  "Parse one `name[idx]?` token into `{:name :index}` (plus `:written`, the
   index exactly as spelled, kept only for a zero index's message), or nil
   if malformed."
  [token]
  (when-let [[_ nm index-str] (re-matches segment-pattern token)]
    (let [index (parse-index index-str)]
      (cond-> {:name nm :index index}
        (and (int? index) (zero? index)) (assoc :written index-str)))))

(defn- zero-index
  "sl-zg4q (Chair, section G): `[0]` — and `[-0]`, `[00]`, every spelling
   that reads as zero — names no member, so it is a malformed reference,
   refused at planning (exit 2), never read at the look. Same type and
   rule as the look's own refusal (`shiftlefter.browser.intent`), which
   stays as the backstop."
  [ref-str written]
  {:error {:type :intent/zero-index
           :message (str ref-str ": index [" written "] is invalid — intent indices are "
                         "1-based: [1] is the first, [-1] the last")
           :input ref-str
           :index written}})

(defn- index-overflow
  [ref-str]
  {:error {:type :intent/invalid-reference
           :message (str "Invalid intent reference: \"" ref-str "\" — an index must fit "
                         Long/MIN_VALUE " to " Long/MAX_VALUE
                         "; a larger one is never read as no index")
           :input ref-str}})

(defn parse-intent-ref
  "Parse an intent reference string into `{:intent :path :raw}`.

   Parameters:
   - ref-str: string like \"Login.submit\", \"Login.submit[1]\", or
     \"Bookmarks.tweet[2].quoted.author\"

   Returns:
   - {:ok {:intent <PascalCase>
           :path  [{:name <lowercase> :index nil|int|:all} ...]   ; >= 1 segment
           :raw   <ref-str>}}
   - {:error {:type :intent/invalid-reference ...}}    on a malformed reference
   - {:error {:type :intent/multiple-wildcards ...}}   on >1 `[*]` (single-[*] MVP)
   - {:error {:type :intent/zero-index ...}}           on `[0]` / `[-0]` (sl-zg4q)"
  [ref-str]
  (if-not (and (string? ref-str) (not (str/blank? ref-str)))
    (invalid-ref ref-str)
    (let [parts (str/split ref-str #"\." -1)
          intent-name (first parts)
          seg-tokens (rest parts)]
      (if-not (and (seq seg-tokens)
                   (re-matches intent-name-pattern intent-name))
        (invalid-ref ref-str)
        (let [segments (map parse-segment seg-tokens)]
          (cond
            (some nil? segments)
            (invalid-ref ref-str)

            (some #(= overflow (:index %)) segments)
            (index-overflow ref-str)

            (some :written segments)
            (zero-index ref-str (some :written segments))

            (> (count (filter #(= :all (:index %)) segments)) 1)
            {:error {:type :intent/multiple-wildcards
                     :message (str "Multiple [*] wildcards in \"" ref-str
                                   "\" are not yet supported (single [*] per address).")
                     :input ref-str}}

            :else
            {:ok {:intent intent-name
                  :path (vec segments)
                  :raw ref-str}}))))))

(defn intent-ref?
  "Returns true if the string looks like an intent reference.
   Quick check: doesn't start with { (which would be raw EDN)."
  [s]
  (and (string? s)
       (not (str/blank? s))
       (not (str/starts-with? s "{"))))

;; -----------------------------------------------------------------------------
;; Flat resolution (base binding; no index, no nesting)
;; -----------------------------------------------------------------------------
;;
;; Resolution returns the **base binding** for an element — the per-interface
;; locator with NO index applied. Indexing (`[n]`/`[-n]`/`[*]`) and nested
;; collection hops are NOT handled here: those need the live DOM and are applied
;; at the browser boundary (`shiftlefter.browser.intent`). This namespace is the
;; pure layer used by callers that only need the flat element binding or a
;; browser-free structural check (e.g. SVO validation).

(defn resolve-intent-ref
  "Resolve a parsed reference to its concrete **base binding** (flat, no index).

   Parameters:
   - intents: loaded intents map from loader/load-all-intents
   - parsed-ref: parsed ref from parse-intent-ref (the :ok value)
   - interface: keyword like :web or :mobile

   Returns:
   - {:ok {:css \"...\"}} or {:ok {:xpath \"...\"}} etc. (the binding, index-free)
   - {:error {...}} if intent/element not found or no binding for interface

   The element is the LAST segment's name; any index and any earlier collection
   hops are ignored here (this is the flat path). Nested resolution lives in
   `shiftlefter.browser.intent/resolve-target`."
  [intents parsed-ref interface]
  (let [{:keys [intent path]} parsed-ref
        element (:name (last path))]
    (loader/get-binding intents intent element interface)))

(defn resolve-intent-string
  "Parse and resolve an intent reference string to its base binding (flat).

   Parameters:
   - intents: loaded intents map
   - ref-str: string like \"Login.submit[1]\"
   - interface: keyword like :web

   Returns:
   - {:ok {:css \"...\"}} on success (base binding; any [n]/[*] is NOT applied)
   - {:error {...}} on parse or resolution failure"
  [intents ref-str interface]
  (let [parse-result (parse-intent-ref ref-str)]
    (if (:error parse-result)
      parse-result
      (resolve-intent-ref intents (:ok parse-result) interface))))

;; -----------------------------------------------------------------------------
;; Static path validation (browser-free; for SVO :unknown-object)
;; -----------------------------------------------------------------------------

(defn shape-only-element-error
  "The error for using an element that has no locator on `interface` (an
   empty binding — `{:bindings {:web {}}}`) as something to find: it only
   declares a :shape, which the capture steps read (sl-b6dg)."
  [intent-name element-name interface]
  {:type :shape-only-element
   :message (str intent-name "." element-name " has no " (name interface) " locator (its "
                 (name interface) " binding is empty): it only declares a :shape, which a capture"
                 " step reads (`matching " intent-name "." element-name "`). A step that finds"
                 " an element cannot use it; give it a locator to click or read it")
   :segment element-name
   :intent intent-name
   :interface interface})

(defn validate-path-static
  "Statically validate a parsed multi-segment reference against the loaded
   schema, WITHOUT a browser. Walks the path: the intent must be known; each
   non-last segment must name a `:collections` entry (the walk descends into the
   referenced component intent); the last segment may be a collection (a terminal
   collection ref like `Bookmarks.tweet[2]`) or an element (checked via
   `get-binding` for `interface`).

   Returns nil when the whole path is structurally valid, else
   `{:message <human-readable> :segment <offending name>}` plus, since
   sl-u2r0, the structured facts a did-you-mean needs: `:type`
   (:unknown-intent | :element-has-children | :no-binding-for-interface |
   :unknown-segment), `:intent` (the intent the offending segment was
   looked up in) and, for :no-binding-for-interface,
   `:available-interfaces`."
  [intents parsed-ref interface]
  (let [{:keys [intent path]} parsed-ref]
    (if-not (loader/known-intent? intents intent)
      {:type :unknown-intent
       :message (str "Unknown intent \"" intent "\"")
       :segment intent
       :intent intent}
      (loop [cur intent
             segs path]
        (let [{nm :name} (first segs)
              terminal? (nil? (next segs))
              coll (loader/get-collection intents cur nm)]
          (cond
            ;; A collection segment: terminal is fine; otherwise descend.
            coll
            (if terminal?
              nil
              (recur (:intent coll) (next segs)))

            ;; A non-terminal element segment can't have children.
            (and (not terminal?) (loader/known-element? intents cur nm))
            {:type :element-has-children
             :message (str "\"" nm "\" is an element in intent \"" cur
                           "\" and cannot have children")
             :segment nm
             :intent cur}

            ;; Terminal element: confirm a binding exists for this interface.
            terminal?
            (let [r (loader/get-binding intents cur nm interface)]
              (cond
                ;; sl-b6dg: an element with an EMPTY binding on this
                ;; interface and a :shape is a readable with no locator —
                ;; the capture steps read its shape (`matching Url.token`),
                ;; but nothing can find it to click or read. Said here, at
                ;; planning, with the way out, instead of a bare
                ;; "Map locator has no valid selector key" at the step.
                (and (:ok r) (= {} (:ok r)))
                (shape-only-element-error cur nm interface)

                :else
                (when (:error r)
                (let [err (:error r)]
                  (cond-> {:type (if (= :intent/no-binding-for-interface (:type err))
                                   :no-binding-for-interface
                                   :unknown-segment)
                           :message (:message err)
                           :segment nm
                           :intent cur}
                    (:available-interfaces err)
                    (assoc :available-interfaces (:available-interfaces err)))))))

            :else
            {:type :unknown-segment
             :message (str "Unknown segment \"" nm "\" in intent \"" cur "\"")
             :segment nm
             :intent cur}))))))

(defn terminal-element
  "Walk a parsed reference's path through the nesting schema to the
   intent that owns its LAST segment (sl-ectw: a :shape lives on that
   element). Non-terminal segments must be collections (the walk descends
   into the referenced component). Returns `{:intent <owner> :element
   <name>}`, or nil when the path cannot be walked — the caller decides
   what an unknown element means. `intents` may be nil (→ nil)."
  [intents parsed-ref]
  (when intents
    (loop [cur (:intent parsed-ref)
           segs (:path parsed-ref)]
      (when-let [{nm :name} (first segs)]
        (if (nil? (next segs))
          {:intent cur :element nm}
          (when-let [coll (loader/get-collection intents cur nm)]
            (recur (:intent coll) (next segs))))))))

;; -----------------------------------------------------------------------------
;; Named locations (sl-3jr4)
;; -----------------------------------------------------------------------------
;;
;; The authored rule (sl-iseq): QUOTED = LITERAL, ALWAYS; BARE = REF — one
;; rule across the whole surface, matching element slots (addresses bare,
;; values quoted). A :location-kind slot value is an intent ref IFF it is a
;; bare PascalCase token (optionally dotted — dotted refs bind so they can
;; fail resolution with a did-you-mean instead of a confusing no-step-binds
;; error). Quoted strings, schemes, paths, and lowercase starts are literals.
;; This classifier is the one shared seam between planning-time SVO
;; validation and runtime step resolution — both must call it, or strict
;; mode drifts from execution.

(def ^:private location-ref-pattern
  "Bare location-ref token: PascalCase name, optional dotted segments.

   TWIN (sl-8bxt): must stay textually identical to the bare-ref branch of
   stepdefs.browser/location-re (a regex splice that can't call this
   classifier). Change both together; extract if a third consumer appears.
   Drift guard: stepdefs/browser_test.clj."
  #"[A-Z][A-Za-z0-9_-]*(?:\.[A-Za-z0-9_-]+)*")

(defn location-ref?
  "True iff `s` is a bare (unquoted) PascalCase token — the ref form for
   :location slots. Quoted strings ('…') and anything with a scheme, slash,
   or lowercase first letter are literal URLs (sl-iseq: quoted = literal,
   always; bare = ref)."
  [s]
  (boolean (and (string? s) (re-matches location-ref-pattern s))))

(defn validate-location-static
  "Statically validate a named-location ref against the loaded schema, WITHOUT
   a browser: the intent must be known, must declare :location, and its entry
   for `interface` must carry a :path.

   Returns nil when valid, else {:type <kind> :message <human-readable>} where
   :type is :unknown-intent | :no-location | :no-location-for-interface
   (callers use it to attach did-you-mean suggestions, sl-q81m).

   opts (sl-ltlf): `{:navigation? true}` — the caller means to NAVIGATE to
   the location, so a parametric :path (`/article/:slug`) is one more
   failure, `:parametric-path`: nothing fills the parameter (no capture-fed
   spelling until the data plane, 0.6); navigation to such a region is by
   affordance. Without the opt a parametric path is valid — the region
   assertion matches it segment-wise."
  ([intents intent-name interface]
   (validate-location-static intents intent-name interface nil))
  ([intents intent-name interface {:keys [navigation?]}]
   (let [location (loader/get-location intents intent-name)
         path (get-in location [interface :path])]
     (cond
       (not (loader/known-intent? intents intent-name))
       {:type :unknown-intent
        :message (str "Unknown intent \"" intent-name "\"")}

       (nil? location)
       {:type :no-location
        :message (str "Intent \"" intent-name "\" declares no :location")}

       (nil? path)
       {:type :no-location-for-interface
        :message (str "Intent \"" intent-name "\" :location has no :path for "
                      "interface " interface)}

       (and navigation? (url-match/parametric-path? path))
       (let [params (url-match/path-params path)]
         {:type :parametric-path
          :path path
          :params params
          :message (str "Intent \"" intent-name "\" :location :path " (pr-str path)
                        (if (seq params)
                          (str " has parameter" (when (next params) "s") " "
                               (str/join ", " (map str params)) " that nothing fills")
                          " ends in a splat, which names a region, not a page")
                        " — navigation to a parametric region is by affordance "
                        "(click the link that leads there); 'should be on "
                        intent-name "' still asserts the region")})

       :else nil))))

(defn located-intents
  "Names of loaded intents whose :location carries a :path for `interface` —
   the did-you-mean candidate pool for named-location refs (sl-q81m)."
  [intents interface]
  (filterv #(some? (get-in (loader/get-location intents %) [interface :path]))
           (:intents intents)))

(defn join-base
  "THE join of an interface's `base-url` and an app path (\"/admin\"):
   trailing slashes of the base stripped, the path appended — exactly one
   slash at the join, and a base's own path segment KEPT (\"http://h/app\" +
   \"/admin\" → \"http://h/app/admin\"). A nil or blank base gives the path
   unchanged. `resolve-location` assembles with it, and so does the
   derived-denials matrix, both to navigate to a door and to judge the
   address it lands on (sl-5tam: judging against the bare door read a page
   mounted under a base path as left)."
  [base-url path]
  (str (str/replace (str base-url) #"/+$" "") path))

(defn resolve-location
  "Resolve a named-location ref to a full URL: the interface's `base-url` plus
   the intent's :location :path. The SINGLE URL-assembly point (sl-4mv8 guard) —
   every caller that turns a NAMED location into a URL goes through here. The
   join is deliberate string concat with pinned exactly-one-slash semantics —
   NOT RFC 3986 resolution (which would drop a base-url's own path segment).
   Location-slot LITERALS have their own assembly point with RFC semantics:
   `shiftlefter.browser.url-match/resolve-literal` (sl-34ec). Two points, two
   rules, both pinned — do not merge them.

   Parameters:
   - intents: loaded intents map from loader/load-all-intents
   - intent-name: string, e.g. \"Feed\" (a bare name per location-ref?)
   - interface: keyword like :web
   - base-url: the interface's :config :base-url (may be nil — that's an error)

   Returns:
   - {:ok \"http://host/path\"} on success (exactly one slash at the join)
   - {:error {:type ... :message ... :intent ... :interface ...}} otherwise"
  [intents intent-name interface base-url]
  (let [location (loader/get-location intents intent-name)
        path (get-in location [interface :path])
        err (fn [type message]
              {:error {:type type :message message
                       :intent intent-name :interface interface}})]
    (cond
      (not (loader/known-intent? intents intent-name))
      (err :intent/unknown-intent
           (str "Unknown intent \"" intent-name "\""))

      (nil? location)
      (err :intent/no-location
           (str "Intent \"" intent-name "\" declares no :location"))

      (nil? path)
      (err :intent/no-location-for-interface
           (str "Intent \"" intent-name "\" :location has no :path for "
                "interface " interface
                (when (contains? location interface)
                  " (binding present but :path absent)")))

      (or (nil? base-url) (str/blank? base-url))
      (err :intent/missing-base-url
           (str "No :base-url configured for interface " interface
                " — set [:interfaces " interface " :config :base-url]"))

      :else
      {:ok (join-base base-url path)})))

(defn resolve-location-with-params
  "The rider (sl-ltlf, from the derived-denials groom sl-64yh R4):
   `resolve-location` with the path's `:name` parameters filled from
   `params`, a keyword-keyed map — the pure assembly a fixture (setup.clj
   handing back a created article's slug) or, later, the data plane will
   feed PROGRAMMATICALLY. There is NO Gherkin spelling for it; the
   capture-fed spelling waits for the data plane (0.6).

   Values are inserted VERBATIM via `str` — no percent-encoding; that is
   the caller's job (the matcher's ruled deferral valve). A trailing `*`
   takes `(:* params)` when present, else is dropped (the region root). A
   key present with a nil value counts as filled (empty segment).

   Returns {:ok url} — the same join as `resolve-location`, the pattern's
   own slashes kept — or the 4-arity's errors, plus
   `{:error {:type :intent/unfilled-path-params :missing [:slug] :path … }}`
   when a `:name` has no entry in `params`."
  [intents intent-name interface base-url params]
  (let [base (resolve-location intents intent-name interface base-url)]
    (if (:error base)
      base
      (let [path    (get-in (loader/get-location intents intent-name) [interface :path])
            missing (vec (remove #(contains? params %) (url-match/path-params path)))]
        (if (seq missing)
          {:error {:type :intent/unfilled-path-params
                   :message (str "Intent \"" intent-name "\" :location :path " (pr-str path)
                                 " has unfilled parameter" (when (next missing) "s") " "
                                 (str/join ", " (map str missing)))
                   :missing missing :path path
                   :intent intent-name :interface interface}}
          ;; sl-xk4v (Warden 0.5.8): the segments are classified as
          ;; matching classifies them (url-match/path-segments: trailing
          ;; slashes stripped), so `/docs/*/` fills its splat as `/docs/*`
          ;; does; the slashes the pattern was written with come back after.
          (let [segs     (url-match/path-segments path)
                trailing (if (= "/" (url-match/normalize-path path))
                           ""
                           (subs path (count (url-match/normalize-path path))))
                last-i   (dec (count segs))
                filled   (keep-indexed
                          (fn [i seg]
                            (cond
                              (and (= "*" seg) (= i last-i)) (some-> (:* params) str)
                              (re-matches #":[A-Za-z][A-Za-z0-9_-]*" seg)
                              (str (get params (keyword (subs seg 1))))
                              :else seg))
                          segs)]
            {:ok (str (str/replace base-url #"/+$" "") "/" (str/join "/" filled) trailing)}))))))
