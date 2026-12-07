(ns shiftlefter.denials.observe
  "ONE LOOK at a browser for one derived-denials check (sl-5ns1; sitting
   ruling S11 and S12's three bins).

   The look sorts what the browser shows into a bin:

   1. REFUSED, OF A DECLARED KIND — the project's refusal classes are tried
      FIRST, in the order the expectations file declares them; the first
      whose `:web` signature matches names the visit. A signature is a map
      of conditions that must all hold (or `:any-of` several such maps):
      `:url-not :region` (the address has LEFT the page under test — its
      door path no longer matches), `:url-not \"/p\"` (the path does not
      start with `/p`), `:region-visible \"X\"` (X is RECOGNIZED — by the
      same recognizer as \"let in\"), `:element-absent true` (a control's
      condition; it never matches a page visit).

         sl-i5a2 (Chair 11-22, superseding S11 part 2's \"an in-place
      refusal wins\"): when a refusal matches while the address is still on
      P's door and P's own landmark is showing too, the look's answer is
      `{:landmark-and-refusal class}` — neither the refusal nor let-in. It
      settles like any answer, and a settled one names the visit
      UNCLASSIFIED (\"the page's landmark and refusal <class> were both
      showing\"): never demonstrated, never an escalation. A refusal whose
      address left the door never reads the landmark.

   THE GUARD: while checking page P, a condition `:region-visible P`
      counts as not matching. Being shown P is never a refusal of P. It
      exists because refusals are tried first: without it the short-form
      kind `{:region-visible \"Login\"}` (\"sent to the login page\") would
      name the visitor's own allowed visit to Login a refusal. The long
      form `{:url-not :region :region-visible \"Login\"}` never needed the
      guard — on a visit to Login the address has not left.

   2. LET IN — the address matches the page's door AND every landmark
      element with a binding for this instance is visible. A page with no
      landmark (or none bound here) is recognized by address alone: the
      weaker grade, carried on the answer.

   3. NEITHER — nil: no answer yet (`settle` keeps looking).

   The recognizer is one function (`recognized`), used for \"let in\" and
   for `:region-visible` alike, so there is one notion of \"this page is
   really showing\". A region with an address and no landmark recognizes by
   address; one with a landmark and no address (an error notice) by its
   landmark alone (the loader refuses a region with neither in a
   signature).

   Driver throws: a transport-class throw (the browser's witness went dark,
   `browser.errors/observation-error?`) PROPAGATES — the executor records
   the visit `:unobserved`; an element that matched TWO things
   (`:intent/ambiguous-element`, sl-jmks) propagates too — the executor
   records the visit unclassified with that reason, never \"absent\".
   sl-b2fz: only ABSENCE reads as \"not visible\" — the resolver's absence
   answers (`browser-intent/absence-types`) and the driver's own \"no such
   element\". Every other failure of a look is a FAILED READ, never
   absence: a reference the resolver cannot read (an unknown segment, a bad
   locator), any other driver answer, a node that went stale at every look.
   It throws `:denials/observation-failed`, and the executor records the
   visit unclassified with that reason."
  (:require [clojure.string :as str]
            [shiftlefter.browser.errors :as browser-errors]
            [shiftlefter.browser.intent :as browser-intent]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.interrupt :as interrupt]
            [shiftlefter.browser.url-match :as url-match]
            [shiftlefter.edn-lines :as edn-lines]
            [shiftlefter.intent.loader :as loader]
            [shiftlefter.intent.resolve :as intent-resolve]))

(def ^:private stale-looks
  "How many times one look is taken again when the element it found went
   stale before it could be read (sl-g42r). Small: each look finds the
   element afresh, and the settle loop above takes further looks anyway."
  3)

(defn ambiguous-element-error
  "sl-jmks: the look found TWO elements for `ref-str` — the glossary's
   mistake, never \"not visible\" (which would read an escalation or a
   denial off a binding that names two things). `n` is the count when the
   adapter or resolver gave one."
  [ref-str n cause]
  (let [msg (str ref-str ": element matched " (or n "more than one") " elements;"
                 " a landmark or control must name exactly one")]
    (ex-info msg {:type :intent/ambiguous-element :ref ref-str :count n
                  :errors [{:type :intent/ambiguous-element :message msg
                            :data {:ref ref-str :count n}}]}
             cause)))

(defn ambiguous-element?
  "Is `e` this namespace's two-matches error?"
  [e]
  (= :intent/ambiguous-element (:type (ex-data e))))

(defn observation-failed-error
  "sl-b2fz: one look at `ref-str` FAILED — it is not an answer about the
   page, so it can never be read as \"absent\" (which a shown check by
   another user would then corroborate into a demonstrated denial). `why`
   says what failed."
  [ref-str why cause]
  (let [msg (str ref-str ": the look failed — " why "; that is not an answer, so it is not read as absent")]
    (ex-info msg {:type :denials/observation-failed :ref ref-str :why why} cause)))

(defn observation-failed?
  "Is `e` this namespace's failed-read error?"
  [e]
  (= :denials/observation-failed (:type (ex-data e))))

(defn- resolved-or-throw
  "The resolver's target, or nil when it says ABSENT (`absence-types`); its
   ambiguous answer (an intent's :root or a collection hop that found
   several, `:intent/ambiguous-root` / `-collection` — sl-xcrv) throws
   the two-matches error (sl-jmks); any other error — a reference the
   resolver cannot read — throws the failed-read error (sl-b2fz), never
   nil."
  [target ref-str]
  (cond
    (not (map? target)) target
    (:errors target)
    (let [errs (:errors target)]
      (if-let [amb (some #(when (#{:intent/ambiguous-element :intent/ambiguous-collection :intent/ambiguous-root} (:type %)) %) errs)]
        (throw (ambiguous-element-error ref-str (get-in amb [:data :count]) nil))
        (if (every? #(contains? browser-intent/absence-types (:type %)) errs)
          nil
          (throw (observation-failed-error
                  ref-str
                  (str "the reference could not be resolved ("
                       (str/join "; " (keep :message (remove #(contains? browser-intent/absence-types (:type %)) errs)))
                       ")")
                  nil)))))
    :else target))

(defn- rethrow-observation
  "Run `f` (one look at `ref-str`: find, then read). A transport-class throw
   propagates (the executor's `:unobserved`); so do the two-matches and
   failed-read errors. The driver's own \"no such element\" — the element
   was not there, or vanished between the find and the read — is ABSENCE:
   false. Nothing else is: a Playwright auto-wait that timed out is a failed
   read here (sl-59jn), since the matrix has no step budget and the timeout
   is Playwright's own on a page that did not answer. A STALE-member throw (found, then its node left the page,
   `browser.errors/stale-member-error?`) is not an answer about the page,
   so the look is taken again, up to `stale-looks` times; stale at every
   look is a failed read (sl-b2fz), as is every other throw — never
   \"not visible\" — except an interrupt, which is rethrown with the
   thread's flag set again (sl-900i): the session aborts."
  [ref-str f]
  (loop [left stale-looks]
    (let [r (try
              (f)
              (catch clojure.lang.ExceptionInfo e
                ;; sl-900i: an interrupt stops the session — never a failed read
                (interrupt/rethrow-if-interrupt! e)
                (cond
                  (browser-errors/observation-error? e) (throw e)
                  ;; sl-jmks: two matches is not absence — loud, to the executor.
                  (ambiguous-element? e) (throw e)
                  (observation-failed? e) (throw e)
                  (browser-errors/stale-member-error? e)
                  (if (pos? left)
                    ::stale
                    (throw (observation-failed-error
                            ref-str (str "the element went stale at each of " (inc stale-looks) " looks") e)))
                  ;; sl-59jn: the STRICT reading — no step budget here, so a
                  ;; Playwright timeout is a look that did not answer, not absence.
                  (browser-errors/no-such-element-error? e) false
                  :else (throw (observation-failed-error ref-str (ex-message e) e))))
              (catch Exception e
                (interrupt/rethrow-if-interrupt! e)
                (throw (observation-failed-error ref-str (str (.getSimpleName (class e)) ": " (ex-message e)) e))))]
      (if (= ::stale r)
        (recur (dec left))
        r))))

(defn- named-read
  "One adapter read (`bp/visible?`, `bp/enabled?`), with the adapters'
   two-matches refusal named for `ref-str` — on EITHER read (sl-b2fz: a
   second match appearing between the visibility and the enabled read was
   an unnamed throw that read as absent)."
  [read browser target ref-str]
  (try (read browser target)
       (catch clojure.lang.ExceptionInfo e
         (if (browser-errors/ambiguous-target? e)
           (throw (ambiguous-element-error ref-str (:count (ex-data e)) e))
           (throw e)))))

(defn element-visible?
  "Is the element `Region.el` visible in `browser` right now? Resolved
   through the browser-aware intent resolver with this instance's bindings;
   an unresolvable or absent element is not visible."
  [browser intents ref-str instance]
  (rethrow-observation
   ref-str
   (fn []
     (let [target (resolved-or-throw
                   (browser-intent/resolve-target browser intents ref-str instance) ref-str)]
       (and (map? target)
            (boolean (named-read bp/visible? browser target ref-str)))))))

(defn control-state
  "One look at the control `Region.el` (S16, sl-tf6n): `:present` — visible
   and the browser reports it enabled; `:disabled` — visible and the
   browser reports it NOT enabled (the backend's own `enabled?`: native
   disabled state on WebDriver; on Playwright `aria-disabled` counts too,
   sl-d5c4); nil — not rendered or not visible. The driver's no-such-element
   while reading the enabled state (the element vanished between the two
   reads) is nil, as for `element-visible?`; any other failure of either
   read throws (`rethrow-observation`)."
  [browser intents ref-str instance]
  (let [state (rethrow-observation
               ref-str
               (fn []
                 (let [target (resolved-or-throw
                               (browser-intent/resolve-target browser intents ref-str instance) ref-str)]
                   (when (and (map? target)
                              (named-read bp/visible? browser target ref-str))
                     (if (named-read bp/enabled? browser target ref-str) :present :disabled)))))]
    (when (keyword? state) state)))

(defn- bound-landmarks
  "The landmark elements of `region` that have a binding for `instance`, as
   `Region.el` refs — nil when the region declares no landmark, or any of
   its elements lacks a binding here (then the grade is address-only, as
   the planner graded the door: sl-snuc pin 1)."
  [intents region instance]
  (let [landmark (loader/get-landmark intents region)]
    (when (and (seq landmark)
               (every? #(:ok (loader/get-binding intents region (name %) instance)) landmark))
      (mapv #(str region "." (name %)) landmark))))

(defn- unreadable-address
  "sl-u4nl: an address the matrix cannot read — java.net.URI refuses it even
   after `url-match/escape-for-uri`, or it is opaque (about:blank) — is a
   FAILED look, never \"left the page\" nor \"on the door\" (the executor:
   unclassified, `:observation-failed`, exit 1)."
  [url why]
  (observation-failed-error (str "the address " (pr-str url)) why nil))

(defn- on-door?
  "Is `url` on the door `path` under `base-url`? The matrix's one read of
   `url-match/region-match`: throws `unreadable-address` on an
   `:unparseable` or `:opaque` answer instead of reading it as a mismatch."
  [base-url path url]
  (let [m (url-match/region-match (intent-resolve/join-base base-url path) url)]
    (case (:reason m)
      :unparseable (throw (unreadable-address url (str "it cannot be parsed (" (:message m) ")")))
      :opaque (throw (unreadable-address url "it has no path, so it is on no page"))
      (nil? m))))

(defn- address-matches?
  "Does `url` sit on `region`'s door for `instance`, the door joined to
   `base-url` as navigation joins it (sl-5tam: `intent-resolve/join-base`)?
   nil-path (no address on this instance) → `:none`, so the caller can tell
   \"no address to match\" from a mismatch. An unreadable address throws
   (`on-door?`)."
  [intents region instance base-url url]
  (if-let [path (get-in (loader/get-location intents region) [instance :path])]
    (on-door? base-url path url)
    :none))

(defn recognized
  "THE recognizer (S11): `{:recognized? bool :grade :landmark|:address-only
   :landmark-seen? bool|nil}` for `region` in `browser` at `url`. Address
   and landmark both when both exist; either alone when only one does.
   The address is the door under `base-url` (the interface's :base-url, nil
   for none), the location the matrix navigated to (sl-5tam)."
  [browser intents region instance base-url url]
  (let [addr (address-matches? intents region instance base-url url)
        refs (bound-landmarks intents region instance)
        grade (if refs :landmark :address-only)
        seen? (when refs
                (every? #(element-visible? browser intents % instance) refs))]
    {:recognized? (boolean
                   (cond
                     (and refs (not= :none addr)) (and addr seen?)
                     refs seen?
                     (not= :none addr) addr
                     :else false))
     :grade grade
     :landmark-seen? seen?}))

(defn- actual-path
  "The region-normalized path of `url`; an unreadable address throws
   (sl-u4nl: never a nil path read as \"/\")."
  [url]
  (let [{:keys [ok error]} (url-match/parse-url url)]
    (cond
      error (throw (unreadable-address url (str "it cannot be parsed (" (:message error) ")")))
      (nil? (:path ok)) (throw (unreadable-address url "it has no path, so it is on no page"))
      :else (url-match/normalize-path (:path ok)))))

(defn- prefix-under-base
  "A signature's `:url-not` path prefix under `base-url`: the PATH of the
   joined address, as written (\"/admin/\" keeps its slash). Note the
   departure from the step-literal rule (`url-match/resolve-literal`, RFC
   3986: '/login' under http://h/app is http://h/login): an expectations
   path is an app path, like a :location :path (Tower's fisk, sl-5tam)."
  [base-url v]
  (let [joined (intent-resolve/join-base base-url v)]
    (or (:path (:ok (url-match/parse-url joined))) v)))

(defn- condition-holds?
  "One signature condition against the look. `page` is the page under test
   (the guard), `door-path` its door. Every path in a signature is an APP
   path, read under `base-url` like a door (sl-5tam): `:url-not :region`
   compares the door as navigated to, `:url-not \"/p\"` the prefix joined
   to the base."
  [browser intents instance base-url url page door-path [k v]]
  (case k
    :url-not (if (= :region v)
               (not (on-door? base-url door-path url))
               (not (str/starts-with? (actual-path url) (prefix-under-base base-url v))))
    :region-visible (if (= v page)
                      false
                      (:recognized? (recognized browser intents v instance base-url url)))
    :element-absent false
    false))

(defn- signature-matches?
  [browser intents instance base-url url page door-path sig]
  (if (contains? sig :any-of)
    (boolean (some #(signature-matches? browser intents instance base-url url page door-path %) (:any-of sig)))
    (and (seq sig)
         (every? #(condition-holds? browser intents instance base-url url page door-path %) sig))))

(defn- landmark-showing?
  "sl-i5a2: is the page under test's OWN landmark showing, at its own door?
   Asked only when a refusal matched. The address comes first: a refusal
   whose address has left the door (a redirect) never reads the landmark,
   so it costs nothing. A page with no landmark bound here has none to
   show (address-only grade). Otherwise THE recognizer (`recognized`):
   its landmark reads are `element-visible?`'s, so a failed read throws
   (a failed look), never \"not showing\"."
  [browser intents page instance base-url url]
  (and (not (false? (address-matches? intents page instance base-url url)))
       (some? (bound-landmarks intents page instance))
       (:recognized? (recognized browser intents page instance base-url url))))

(defn look
  "One look for a DIRECT check. `classes` is the ordered vector
   `[{:class kw :signature sig} …]` (file order; `sig` the class's `:web`
   signature). Returns `{:answer :let-in | class-kw | {:landmark-and-refusal
   class-kw} | nil :url s :grade g :landmark-seen? b}` — the map when a
   refusal matched at the page's own door while its landmark was showing
   (sl-i5a2)."
  [browser {:keys [intents instance base-url page door-path classes]}]
  (let [url (str (bp/get-url browser))
        refusal (some (fn [{:keys [class signature]}]
                        (when (signature-matches? browser intents instance base-url url page door-path signature)
                          class))
                      classes)]
    (if refusal
      (if (landmark-showing? browser intents page instance base-url url)
        ;; sl-i5a2 (Chair 11-22): the page's own landmark AND an in-page
        ;; refusal — an answer of its own, which settles like any other and
        ;; names the visit unclassified (the executor); never the refusal
        {:answer {:landmark-and-refusal refusal} :url url :grade :landmark :landmark-seen? true}
        {:answer refusal :url url})
      (let [{:keys [recognized? grade landmark-seen?]} (recognized browser intents page instance base-url url)]
        {:answer (when recognized? :let-in)
         :url url :grade grade :landmark-seen? landmark-seen?}))))

(defn element-answers
  "`{class #{:absent | :disabled …}}` — for each refusal class whose `:web`
   signature reads a control, the control answers it accepts: an
   `:element-absent` alternative accepts `:absent`, an `:element-disabled`
   one `:disabled`; `:any-of` unions them. A page class is not in the map.
   `verdict/judge` reads a refusal control's expectation through it (S16)."
  [{:keys [data]}]
  (into {}
        (for [[cls spec] (:denial-classes data)
              :let [web (get-in spec [:signatures :web])
                    alts (if (and (map? web) (contains? web :any-of)) (:any-of web) [web])
                    answers (set (for [alt alts
                                       :when (map? alt)
                                       [k v] alt
                                       :when (true? v)
                                       a (case k :element-absent [:absent] :element-disabled [:disabled] nil)]
                                   a))]
              :when (seq answers)]
          [cls answers])))

(defn web-classes
  "The expectations file's refusal classes in file order, each with its
   `:web` signature: `[{:class kw :signature sig} …]`. The order is the
   file's own (`:denial-classes` entry lines, via the indexed read), so
   \"first match in declared order\" means what the author wrote."
  [{:keys [data indexed content]}]
  (let [classes (:denial-classes data)
        ;; sl-omb7 (Chair 11-20: file order): the keys as the author wrote
        ;; them — the reader the planner uses for :allowed — so two classes
        ;; on one line keep their declaration order
        order (edn-lines/key-order content indexed [:denial-classes])
        ;; when the index cannot vouch: the class value's line, and inside
        ;; a line the map's own order — NEVER the class name (a name sort
        ;; would let a rename change which class a page matches)
        line-of (fn [k] (or (some-> (get (:denial-classes indexed) k) meta :line) Long/MAX_VALUE))
        ks (or order
               (->> (map-indexed vector (keys classes))
                    (sort-by (fn [[i k]] [(line-of k) i]))
                    (mapv second)))]
    (mapv (fn [k] {:class k :signature (get-in classes [k :signatures :web])}) ks)))
