(ns shiftlefter.denials.expectations
  "The expectations file — `sl/expectations.edn`, the one place a project
   says who is allowed at which page and what SHOULD happen to everyone
   else who arrives there (sl-lqhv, from the lane A groom R5/R7/R8/R9 on
   sl-64yh; the allowed set DECLARED since sl-xl0c, stage 2 sitting
   rulings S3/S4 in notes/derived-denials-stage2-sitting-2026-11-13.md).

   ## Home

   A SIBLING OF THE ACTIVE CONFIG with a fixed name, like setup.clj and
   hooks.clj — no config key points at it. Absent file = no matrix, every
   surface byte-identical to a project without one.

   ## Shape

   {:expectations/version 1
    :default  {:expect :denied/redirect                ; MANDATORY, a denial class
               :element :denied/absent}                ; the refusal a CONTROL gets (needed once :allowed names one)
    :defaults {:member {:expect :denied/forbidden}}   ; optional per-subject-type rows (pages only)
    :denial-classes                                  ; project-declared, in match order
    {:denied/redirect  {:desc \"bounced to Login\"
                        :signatures {:web {:url-not :region :region-visible \"Login\"}}}
     :denied/forbidden {:desc \"the forbidden page\"
                        :signatures {:web {:any-of [{:region-visible \"Forbidden\"}
                                                    {:region-visible \"NotAllowed\"}]}}}
     :denied/absent    {:desc \"affordance not rendered\"
                        :signatures {:web {:element-absent true}}}}
    :allowed                                         ; WHO IS ALLOWED, page-keyed — and WHO IS SHOWN, control-keyed
    {\"Home\"      :any                               ; every declared subject type
     \"Login\"     #{:guest}
     \"Dashboard\" #{:member :admin}
     \"Admin\"     #{:admin}
     \"Vault\"     #{}                                 ; nobody: a denial check per type
     \"Nav.admin-link\" #{:admin}}                     ; a CONTROL (S18, sl-ilq3): shown to admins, refused by :default :element to the rest
    :cells                                           ; SPARSE — what differs from the default
    [{:region \"Admin\" :subject :member :expect #{:denied/forbidden :denied/hidden}} ; tolerance = a declared set
     {:element \"Nav.admin-link\" :subject #{:guest :member} :expect :denied/absent} ; presence row, a set of types
     {:region \"Admin\" :subject :guest :interface :web-tor :expect :denied/hidden}]}

   Pages are intent names as written (PascalCase strings); elements are
   `Region.element` references (a dotted `:allowed` key IS a control:
   S18); subjects are glossary TYPES (keywords), one or a set. A file whose
   `:allowed` names a control needs `:default :element`, an ELEMENT class —
   one whose every `:web` alternative is an element signature
   (`{:element-absent true}` today) — and a `:cells` element row's class
   must be one too. A page with a door that `:allowed` never mentions is
   UNMEASURED (named, warned, never an error — S1). `:expect :allowed` in a
   row or a per-subject default is an error pointing at `:allowed`: sharing
   is declared there and nowhere else. A type both in a page's `:allowed`
   set and named by a denial row for that page is an error naming both
   lines. `:web` signatures are browser-observable facts — `:region-visible`
   (an intent name), `:url-not` (a literal prefix, or `:region` for the
   cell's own location pattern) and `:element-absent true` — singly or under
   `:any-of`. Signatures under any other interface key (`:api`) are
   accepted as data and read by nothing in this release.

   ## Vocabulary

   `:expect` and `:observed` are the words. `:allow`, `:grant`, `:permit`
   and `:policy` as KEYS at any depth are an error: the file describes
   outcomes, it is not a rulebook, and the validator is the mechanical half
   of that guard (strings are never inspected — a `:desc` may say
   \"permit\").

   ## Lints

   ERROR (exit 2, each with the file and the line of the offending entry):
   missing/invalid `:default`, a default that is not a denial class, a
   control in `:allowed` with no `:default :element`
   (`:expectations/missing-element-default`), an `:element` default or an
   element row naming a class that is not an element class
   (`:expectations/not-an-element-class`), bad
   version, forbidden vocabulary, a malformed `:allowed` section (not a
   map; a page that is no intent; a control that resolves on no web
   instance; a value that is neither a set of subject
   types nor `:any`; a type that is no subject type), `:expect :allowed`
   in a row or a per-subject default (`:expectations/allowed-is-declared`),
   a type both allowed and denied on one page
   (`:expectations/allowed-and-denied`, both lines named), unknown region /
   element / subject / class / interface in a row, a malformed row, a
   duplicate cell, an unparseable signature, a `:region-visible` that names
   a region nothing could recognize (no `:location` on a web instance and
   no `:landmark` — `:expectations/signature-unrecognizable`, S11), two
   classes with the same signature (a tie the first-match rule could not
   break honestly), and a subject whose `:session` cannot be provisioned
   as written (`:expectations/subject-session` — the session is keyed by
   interface, S10; `:auth :costume` needs the type's `:wears`, S9; see
   `session-issues`). The WARNINGS — a page with a door that `:allowed`
   never mentions; an `:allowed` line for a page with no door; a worn
   costume absent from `:costumes` — need the doors and are emitted by the
   planner.

   `read-file` and `find-file` touch the filesystem; `validate` is pure."
  (:require [babashka.fs :as fs]
            [clojure.set :as set]
            [clojure.string :as str]
            [shiftlefter.config :as config]
            [shiftlefter.denials.expectations-spec :as xspec]
            [shiftlefter.edn-lines :as edn-lines]
            [shiftlefter.intent.loader :as loader]
            [shiftlefter.intent.resolve :as intent-resolve]
            [shiftlefter.spec-keys :as spec-keys]
            [shiftlefter.svo.glossary :as svo-glossary]))

(def file-name "expectations.edn")

(def forbidden-keys
  "Keys the file may not use anywhere (C6): the rulebook vocabulary."
  #{:allow :grant :permit :policy})

(def web-signature-keys #{:region-visible :url-not :element-absent :element-disabled})

(def element-signature-keys
  "The conditions that read a CONTROL, not a page (S18): `:element-absent`
   (not rendered) and `:element-disabled` (rendered, and the browser
   reports it not enabled — S16, sl-tf6n)."
  #{:element-absent :element-disabled})

(def supported-version 1)

(defn element-ref?
  "Is this `:allowed` key a control (`Region.element`) rather than a page?
   Intent names never carry a dot."
  [k]
  (and (string? k) (str/includes? k ".")))

(defn- control-region
  "The page a control (`Region.element`) belongs to, or nil when the ref
   does not parse (another lint names it)."
  [ref]
  (:intent (:ok (intent-resolve/parse-intent-ref ref))))

;; -----------------------------------------------------------------------------
;; Locate + read
;; -----------------------------------------------------------------------------

(defn find-file
  "The expectations file beside the active config, or nil. `config-or-path`
   is the resolved project context / config map (`:config-path`) or the
   config path itself; nil (built-in defaults, no config file) means no
   project root and therefore no expectations."
  [config-or-path]
  (let [config-path (if (map? config-or-path)
                      (:config-path config-or-path)
                      config-or-path)]
    (when config-path
      (let [base (or (some-> config-path fs/parent str) ".")
            path (str (fs/path base file-name))]
        (when (fs/exists? path)
          (str (fs/real-path path)))))))

(defn- read-error
  "The one reader failure, with the line the reader got to when it can say."
  [path ^Throwable e]
  (let [line (or (:line (ex-data e))
                 (some->> (ex-message e) (re-find #"line (\d+)") second parse-long))]
    {:type :expectations/unreadable
     :message (str "expectations.edn could not be read: " (ex-message e))
     :def-site (cond-> {:file path} line (assoc :line line))}))

(defn read-file
  "Read the file at `path`. Returns `{:ok {:data m :indexed m' :content s
   :path path}}` — `:indexed` is the same value with :line metadata on
   every collection (nil when the index pass cannot vouch for itself;
   def-sites then name the file alone), `:content` the text (the planner
   recovers the `:allowed` page order from it) — or `{:error issue}` for
   anything the reader rejects, duplicate keys included."
  [path]
  (try
    (let [content (slurp path)
          ;; sl-749r: the file is ONE form; a second is one the plan would
          ;; silently drop (edn-lines/read-one, shared with intent files)
          {:keys [data trailing-line empty]} (edn-lines/read-one content)]
      (cond
        empty
        {:error {:type :expectations/unreadable
                 :message "expectations.edn is empty"
                 :def-site {:file path :line 1}}}

        trailing-line
        {:error {:type :expectations/unreadable
                 :message (str "expectations.edn holds more than one form; the second starts at line "
                               trailing-line " — the file is one map")
                 :def-site {:file path :line trailing-line}}}

        :else
        {:ok {:data data
              :indexed (edn-lines/index content data)
              :content content
              :path path}}))
    (catch Throwable e
      {:error (read-error path e)})))

;; -----------------------------------------------------------------------------
;; Validation helpers
;; -----------------------------------------------------------------------------

(defn- site
  "A def-site for the collection at `path` inside the indexed value —
   the entry's own line when the index has it; else (sl-xyo0: a scalar
   where a map belongs carries no line of its own) the line of the nearest
   enclosing collection that has one; else the file alone."
  [{:keys [indexed path]} coll-path]
  (let [line (when indexed
               (some #(edn-lines/line-of indexed %)
                     (take-while some? (iterate #(when (seq %) (pop (vec %))) (vec coll-path)))))]
    (cond-> {:file path} line (assoc :line line))))

(defn- issue [type message def-site & [extra]]
  (merge {:type type :message message :def-site def-site} extra))

(defn- forbidden-vocabulary-issues
  "Walk every map at any depth (inside vectors and sets too) and report each
   forbidden KEY. Values are never inspected (P2). Walks the indexed value
   when there is one so each hit carries the line of the map it sits in."
  [{:keys [data indexed path]}]
  (let [root (or indexed data)]
    (letfn [(walk [v]
              (cond
                (map? v)
                (concat
                 (for [k (keys v) :when (contains? forbidden-keys k)]
                   (issue :expectations/forbidden-vocabulary
                          (str "expectations.edn uses " (pr-str k)
                               " as a key — the vocabulary is :expect / :observed;"
                               " this file describes outcomes, it is not a rulebook")
                          (cond-> {:file path}
                            (:line (meta v)) (assoc :line (:line (meta v))))
                          {:key k}))
                 (mapcat walk (vals v)))
                (or (sequential? v) (set? v)) (mapcat walk v)
                :else nil))]
      (vec (walk root)))))

(defn- expect-value?
  "A legal row :expect: one class keyword, or a non-empty set of class
   keywords (declared tolerance, R5). `:allowed` is NOT one — sharing is
   declared in the `:allowed` section (S4), and the row lints say so."
  [v]
  (or (and (keyword? v) (not= :allowed v))
      (and (set? v) (seq v) (every? keyword? v) (not (contains? v :allowed)))))

(defn- expect-classes [v]
  (cond (keyword? v) #{v}
        (set? v) v
        :else #{}))

(defn- allowed-is-declared
  "The one message for `:expect :allowed` anywhere but the `:allowed`
   section."
  [where hint def-site]
  (issue :expectations/allowed-is-declared
         (str where " says :expect :allowed — who is allowed is declared under :allowed,"
              " not as a row: " hint)
         def-site))

(defn row-subjects
  "The subject types a row names: `:subject` is one keyword or a set."
  [row]
  (let [s (:subject row)]
    (cond (set? s) s (nil? s) #{nil} :else #{s})))

(defn- web-instances [interfaces]
  (->> interfaces
       (filter (fn [[_ idef]] (= :web (:type idef))))
       (map key)
       sort
       vec))

(defn- recognizable?
  "S11: a region the one recognizer can act on — a `:location` path on a
   configured web instance, or a `:landmark`."
  [intents interfaces region]
  (let [loc (loader/get-location intents region)]
    (boolean (or (some #(string? (get-in loc [% :path])) (web-instances interfaces))
                 (seq (loader/get-landmark intents region))))))

(defn- signature-map-problem
  "nil when `m` is one well-formed :web signature map, else `[type reason]`
   — `:expectations/unparseable-signature` for a shape the reader cannot
   use, `:expectations/signature-unrecognizable` for a `:region-visible`
   naming a region with neither an address nor a landmark (S11: nothing
   could ever recognize it, so the signature could never match)."
  [m {:keys [intents interfaces]}]
  (let [bad (fn [s] [:expectations/unparseable-signature s])]
    (cond
      (not (map? m)) (bad (str "a signature is a map, got " (pr-str m)))
      (empty? m) (bad "a signature must name at least one observable fact")
      (seq (set/difference (set (keys m)) web-signature-keys))
      (bad (str "unknown signature key(s) "
                ;; sl-xyo0: keys of any type (a string beside a keyword
                ;; cannot be compared) — sorted by their printed form
                (pr-str (vec (sort-by pr-str (set/difference (set (keys m)) web-signature-keys))))
                " — :web signatures know :region-visible, :url-not, :element-absent and :element-disabled"))
      (and (contains? m :region-visible)
           (not (and (string? (:region-visible m))
                     (loader/known-intent? intents (:region-visible m)))))
      (bad (str ":region-visible names no declared intent: " (pr-str (:region-visible m))))
      (and (contains? m :region-visible)
           (not (recognizable? intents interfaces (:region-visible m))))
      [:expectations/signature-unrecognizable
       (str ":region-visible " (pr-str (:region-visible m)) " names a region with no :location"
            " on a web instance and no :landmark — nothing could recognize it, so this"
            " signature could never match; give the intent a :landmark (the element that"
            " means the refusal is showing)")]
      (and (contains? m :url-not)
           (not (or (= :region (:url-not m))
                    (and (string? (:url-not m)) (str/starts-with? (:url-not m) "/")))))
      (bad (str ":url-not is a literal path prefix (\"/admin\") or :region (the cell's own location), got "
                (pr-str (:url-not m))))
      (and (contains? m :element-absent) (not (true? (:element-absent m))))
      (bad (str ":element-absent takes true, got " (pr-str (:element-absent m))))
      (and (contains? m :element-disabled) (not (true? (:element-disabled m))))
      (bad (str ":element-disabled takes true, got " (pr-str (:element-disabled m))))
      ;; S16: one map is a conjunction; a control cannot be both not
      ;; rendered and rendered-disabled. "Either" is a set of classes on
      ;; the row, or two alternatives under :any-of.
      (and (contains? m :element-absent) (contains? m :element-disabled))
      (bad (str ":element-absent and :element-disabled in one signature can never both hold"
                " — declare two classes (or two :any-of alternatives) and say #{…} on the row"))
      :else nil)))

(defn- signature-alternatives
  "The :web signature as a set of alternative maps ({:any-of [...]} or one
   map), or nil when absent."
  [web-sig]
  (when (some? web-sig)
    (if (and (map? web-sig) (contains? web-sig :any-of))
      ;; sl-xyo0: only a sequence of alternatives is one — a scalar
      ;; (`:any-of 1`) is the class pass's shape issue, never a `set` of it
      (let [alts (:any-of web-sig)] (when (sequential? alts) alts))
      [web-sig])))

(defn element-class?
  "Is `cls` (declared in `classes`) an ELEMENT class — one whose `:web`
   signature is an element signature (every alternative made of element
   conditions)? A class with no `:web` signature is not. Read through the
   spec's `class-kind` (sl-s6lj), the one classifier."
  [classes cls]
  (= :element (xspec/class-kind classes cls)))

(def ^:private reserved-class-names
  "sl-cyg0: the words the matrix itself answers or expects with, each with
   the refusal's message. A class may not be named one of them: the judge
   compares answers to these words, so a class called `:let-in` would read
   a refusal as entry and one called `:present` a refused control as shown.
   Only the BARE keywords — `:denied/absent` is an ordinary class name."
  {:allowed ":allowed is the positive outcome, not a denial class"
   :let-in ":let-in is a page visit's answer when the visitor was let in, not a denial class; name the class for what the app does (:sent-to-login, :forbidden)"
   :present ":present is a control's answer when it was shown and enabled, not a denial class; name the class for what the app does (:hidden, :greyed-out)"
   :absent ":absent is a control's answer when it was not rendered, not a denial class; name the class for what the app does (:hidden)"
   :disabled ":disabled is a control's answer when it was rendered disabled, not a denial class; name the class for what the app does (:greyed-out)"})

(defn- class-issues
  [{:keys [data] :as loaded} ctx]
  (let [classes (:denial-classes data)]
    (cond
      (not (contains? data :denial-classes))
      [(issue :expectations/missing-classes
              "expectations.edn declares no :denial-classes — a project names how its app denies (at least one class, with its :web signature)"
              (site loaded []))]

      (not (map? classes))
      [(issue :expectations/bad-class
              (str ":denial-classes must be a map of class keyword → {:desc … :signatures …}, got "
                   (pr-str classes))
              (site loaded [:denial-classes]))]

      :else
      (vec
       (for [[cls spec] classes
             :let [s (site loaded [:denial-classes cls])
                   bad (fn [msg] [:expectations/unparseable-signature msg])]
             [type problem]
             (cond
               (not (keyword? cls))
               [(bad (str "denial class names are keywords, got " (pr-str cls)))]
               (contains? reserved-class-names cls)
               [(bad (reserved-class-names cls))]
               ;; sl-5a31: the record's spec takes a namespaced class (its
               ;; :expected and :seen :answer); a bare one loaded, ran and
               ;; wrote a record its own spec refuses
               (not (qualified-keyword? cls))
               [[:expectations/unqualified-class
                 (str "denial class " (pr-str cls) " needs a namespace, like "
                      (pr-str (keyword "denied" (name cls)))
                      " — a class name is a namespaced keyword, so the record can name it")]]
               (not (map? spec))
               [(bad (str "class " (pr-str cls) " must be a map with :desc and :signatures, got " (pr-str spec)))]
               :else
               (concat
                (when-not (string? (:desc spec))
                  [(bad (str "class " (pr-str cls) " needs a :desc string"))])
                (when-not (map? (:signatures spec))
                  [(bad (str "class " (pr-str cls) " needs :signatures {:web …}"))])
                (when (map? (:signatures spec))
                  (let [web (get (:signatures spec) :web)
                        alts (signature-alternatives web)]
                    (cond
                      (nil? web) nil
                      (and (map? web) (contains? web :any-of)
                           (not (and (vector? (:any-of web)) (seq (:any-of web)))))
                      [(bad (str "class " (pr-str cls) " :any-of must be a non-empty vector of signature maps"))]
                      ;; sl-tgi8: the alternatives wrapper holds nothing else —
                      ;; a sibling (or a typo of one) was silently never read
                      (and (map? web) (contains? web :any-of) (> (count web) 1))
                      (let [siblings (sort (map pr-str (remove #{:any-of} (keys web))))]
                        [(bad (str "class " (pr-str cls) " :any-of stands alone in its map, but it has "
                                   (str/join ", " siblings) " beside it, which would never be read;"
                                   " put the condition inside each alternative"))])
                      :else
                      (let [alt-problems (keep (fn [alt]
                                                 (when-let [[type reason] (signature-map-problem alt ctx)]
                                                   [type (str "class " (pr-str cls) ": " reason)]))
                                               alts)]
                        (cond
                          (seq alt-problems) alt-problems
                          ;; sl-l4i6 (b): every alternative reads, but the
                          ;; class is neither kind — a page condition with
                          ;; an element condition, in one map or across
                          ;; :any-of. It fit both kinds of slot: on a
                          ;; control the page condition was never read, on
                          ;; a page the element condition is constant false
                          (nil? (xspec/class-kind classes cls))
                          [[:expectations/mixed-signature
                            (str "class " (pr-str cls) " mixes page conditions (:region-visible,"
                                 " :url-not) with element conditions (:element-absent,"
                                 " :element-disabled) — a class is a page refusal or an element"
                                 " refusal, not both; split it into two classes")]]
                          :else nil)))))))]
         (issue type problem s {:class cls}))))))

(defn- signature-tie-issues
  "Two classes whose :web signatures are the same set of alternatives: the
   first-match rule would pick by declaration order and call it a class —
   a load-time lint, never a silent tie-break (A2)."
  [{:keys [data] :as loaded}]
  (let [classes (:denial-classes data)]
    (when (map? classes)
      (let [sigs (for [[cls spec] classes
                       :when (and (keyword? cls) (map? spec) (map? (:signatures spec)))
                       :let [alts (signature-alternatives (get (:signatures spec) :web))]
                       :when alts]
                   [cls (set alts)])]
        (vec
         (for [[a sa] sigs
               [b sb] sigs
               :when (and (= sa sb) (neg? (compare (str a) (str b))))]
           (issue :expectations/signature-tie
                  (str "classes " (pr-str a) " and " (pr-str b)
                       " declare the same :web signature — first-match would pick by declaration order;"
                       " merge them or make one look differ")
                  (site loaded [:denial-classes b])
                  {:classes [a b]})))))))

(defn- controls-in-allowed
  "The control keys of `:allowed`, in the map's order (the planner recovers
   file order; a lint needs only the names)."
  [data]
  (when (map? (:allowed data))
    (vec (filter element-ref? (keys (:allowed data))))))

(defn- element-default-issues
  "S18 point 1: `:default :element` — required once `:allowed` names a
   control; when present, a declared ELEMENT class (or a set of them)."
  [{:keys [data] :as loaded} class-names]
  (let [d (:default data)
        controls (controls-in-allowed data)
        s (site loaded [:default])]
    (cond
      (not (contains? d :element))
      (when (seq controls)
        [(issue :expectations/missing-element-default
                (str ":allowed names " (if (= 1 (count controls)) "a control" "controls") " ("
                     (str/join ", " controls) ") but :default has no :element — the refusal a"
                     " control gets for everyone not listed must be written down:"
                     " {:default {:expect " (pr-str (:expect d)) " :element :denied/absent}}")
                s {:controls controls})])
      (= :allowed (:element d))
      [(allowed-is-declared ":default :element" "list the types shown a control on its :allowed line" s)]
      (not (expect-value? (:element d)))
      [(issue :expectations/unknown-class
              (str ":default :element must be an element class keyword or a set of them, got " (pr-str (:element d)))
              s)]
      :else
      ;; sl-s6lj: whether a declared class FITS this slot is the one
      ;; class-slot rule's (class-slot-issues); only undeclared classes here
      (vec (for [c (expect-classes (:element d))
                 :when (not (contains? class-names c))]
             (issue :expectations/unknown-class
                    (str ":default :element names undeclared class " (pr-str c)) s {:class c}))))))

(defn- default-issues
  [{:keys [data] :as loaded} class-names]
  (let [d (:default data)]
    (cond
      (not (contains? data :default))
      [(issue :expectations/missing-default
              "expectations.edn has no :default — the fail-closed rule must be written down: {:default {:expect <denial class>}}"
              (site loaded []))]
      (not (and (map? d) (contains? d :expect)))
      [(issue :expectations/missing-default
              (str ":default must be {:expect <denial class>}, got " (pr-str d))
              (site loaded [:default]))]
      (= :allowed (:expect d))
      [(issue :expectations/default-not-a-denial
              ":default {:expect :allowed} is fail-open — the mandatory default exists to make the fail-closed rule visible; name a denial class"
              (site loaded [:default]))]
      (not (expect-value? (:expect d)))
      [(issue :expectations/unknown-class
              (str ":default :expect must be a denial class keyword or a set of them, got " (pr-str (:expect d)))
              (site loaded [:default]))]
      :else
      (vec (concat
            (for [c (expect-classes (:expect d)) :when (not (contains? class-names c))]
              (issue :expectations/unknown-class
                     (str ":default names undeclared class " (pr-str c))
                     (site loaded [:default]) {:class c}))
            (remove nil? (element-default-issues loaded class-names)))))))

(defn- subject-types [glossary]
  (set (keys (:subjects glossary))))

(defn- defaults-issues
  [{:keys [data] :as loaded} glossary class-names]
  (let [rows (:defaults data)]
    (cond
      (not (contains? data :defaults)) []
      (not (map? rows))
      [(issue :expectations/bad-row
              (str ":defaults must be a map of subject type → {:expect …}, got " (pr-str rows))
              (site loaded [:defaults]))]
      :else
      (vec
       (for [[subj row] rows
             :let [s (site loaded [:defaults subj])]
             i (concat
                (when-not (contains? (subject-types glossary) subj)
                  [(issue :expectations/unknown-subject
                          (str ":defaults names " (pr-str subj)
                               ", not a subject TYPE in the subjects glossary (known: "
                               (pr-str (vec (sort-by str (subject-types glossary)))) ")")
                          s {:subject subj})])
                (cond
                  (and (map? row) (= :allowed (:expect row)))
                  [(allowed-is-declared (str ":defaults row for " (pr-str subj))
                                        (str "add " (pr-str subj) " to the set of every page it may enter") s)]
                  (not (and (map? row) (expect-value? (:expect row))))
                  [(issue :expectations/bad-row
                          (str ":defaults row for " (pr-str subj) " must be {:expect <class | #{classes}>}, got " (pr-str row))
                          s)]
                  :else
                  (for [c (expect-classes (:expect row)) :when (not (contains? class-names c))]
                    (issue :expectations/unknown-class
                           (str ":defaults row for " (pr-str subj) " names undeclared class " (pr-str c))
                           s {:class c}))))]
         i)))))

;; -----------------------------------------------------------------------------
;; The :allowed section (S4)
;; -----------------------------------------------------------------------------

(declare element-problem)

(defn- allowed-issues
  "The page-keyed `:allowed` map: every key a known intent, every value
   `:any` or a set (empty allowed — S4 pin: no allowed type, a denial
   check per type) of subject TYPES."
  [{:keys [data indexed path] :as loaded} {:keys [intents glossary interfaces]}]
  (let [a (:allowed data)]
    (cond
      (not (contains? data :allowed)) []
      (not (map? a))
      [(issue :expectations/bad-row
              (str ":allowed must be a map of page → #{subject types} | :any, got " (pr-str a))
              (site loaded [:allowed]))]
      :else
      (let [lines (edn-lines/entry-lines (:content loaded) indexed [:allowed])]
        (vec
         (for [[page v] a
               :let [s (cond-> {:file path} (get lines page) (assoc :line (get lines page)))]
               i (concat
                  (cond
                    ;; S18: a dotted key is a control — the element lint
                    ;; the rows already have.
                    (element-ref? page)
                    (when-let [p (element-problem page intents (web-instances interfaces))]
                      [(issue :expectations/unknown-element
                              (str ":allowed names control " (pr-str page) ": " p)
                              s {:element page})])
                    (not (and (string? page) (loader/known-intent? intents page)))
                    [(issue :expectations/unknown-region
                            (str ":allowed names unknown page " (pr-str page)
                                 " (known intents: " (pr-str (vec (sort (:intents intents)))) ")")
                            s {:region page})])
                  (cond
                    (= :any v) nil
                    (not (and (set? v) (every? keyword? v)))
                    [(issue :expectations/bad-row
                            (str ":allowed value for " (pr-str page)
                                 " is a set of subject types (#{} for none) or :any, got " (pr-str v))
                            s)]
                    :else
                    (for [t v :when (not (contains? (subject-types glossary) t))]
                      (issue :expectations/unknown-subject
                             (str ":allowed for " (pr-str page) " names " (pr-str t)
                                  ", not a subject TYPE in the subjects glossary (known: "
                                  (pr-str (vec (sort-by str (subject-types glossary)))) ")")
                             s {:subject t}))))]
           i))))))

(defn- allowed-and-denied-issues
  "A type both in a page's `:allowed` set (or the page is `:any`) and
   named by a denial row for that page: an error on the row naming the
   `:allowed` line too (S4). The same for a control (S18): a type shown a
   control cannot also be refused it."
  [{:keys [data indexed] :as loaded}]
  (let [a (when (map? (:allowed data)) (:allowed data))
        lines (edn-lines/entry-lines (:content loaded) indexed [:allowed])]
    (vec
     (for [[i row] (map-indexed vector (:cells data))
           :let [place (when (map? row) (or (:region row) (:element row)))]
           :when (and (string? place) (contains? a place))
           :let [v (get a place)
                 control? (contains? row :element)]
           t (row-subjects row)
           :when (or (= :any v) (and (set? v) (contains? v t)))]
       (issue :expectations/allowed-and-denied
              (str "cell row " (if control? "refuses " "denies ") (pr-str t) " "
                   (if control? "the control " "at ") place " but :allowed"
                   (if (= :any v) " says :any" (str " lists " (pr-str t)))
                   (if control? " as shown it" " for that page")
                   " (line " (or (get lines place) "?")
                   ") — one of the two lines is wrong")
              (site loaded [:cells i])
              {:region (:region row) :element (:element row) :subject t
               :allowed-line (get lines place)})))))

(defn- element-problem
  "nil when `ref` names an element that resolves on some web instance, else
   the reason."
  [ref intents web-ifaces]
  (let [parsed (intent-resolve/parse-intent-ref ref)]
    (cond
      (not (string? ref)) (str ":element must be a \"Region.element\" string, got " (pr-str ref))
      (:error parsed) (-> parsed :error :message)
      ;; sl-rgye (Chair 11-20): a control is ONE element; a `[*]` anywhere
      ;; on its address — the terminal element or a parent collection —
      ;; names every match, which no presence check can read
      (some #(= :all (:index %)) (:path (:ok parsed)))
      (let [seg (:name (first (filter #(= :all (:index %)) (:path (:ok parsed)))))]
        (str "a control is ONE element; [*] on '" seg "' names every match — drop it, or name one with [n]"))
      (empty? web-ifaces) "no :web interface is configured, so no element can be probed"
      :else
      (let [results (map #(intent-resolve/validate-path-static intents (:ok parsed) %) web-ifaces)]
        (when (every? some? results)
          (:message (first results)))))))

(defn- cell-issues
  [{:keys [data] :as loaded} {:keys [intents glossary interfaces]} class-names]
  (let [rows (:cells data)
        web-ifaces (web-instances interfaces)]
    (cond
      (not (contains? data :cells)) []
      ;; sl-l4i6 (a): a LIST loaded, and the class-slot spec (which reads
      ;; vectors) never saw its rows — a page class on a control row passed
      (not (vector? rows))
      [(issue (if (sequential? rows) :expectations/invalid-cells :expectations/bad-row)
              (if (sequential? rows)
                (str ":cells is a list; write it as a vector [ … ] of rows"
                     " (the file's other lints read only a vector)")
                (str ":cells must be a vector of rows, got " (pr-str rows)))
              (site loaded [:cells]))]
      :else
      (let [per-row
            (vec
             (mapcat
              (fn [[i row]]
                (let [s (site loaded [:cells i])
                      ;; sl-xyo0: shape before descent — a row that is
                      ;; not a map is the bad-row issue below, never a throw
                      has-region? (and (map? row) (contains? row :region))
                      has-element? (and (map? row) (contains? row :element))]
                  (cond
                    (not (map? row))
                    [(issue :expectations/bad-row (str "cell row must be a map, got " (pr-str row)) s)]

                    (= has-region? has-element?)
                    [(issue :expectations/bad-row
                            (str "a cell row names exactly one of :region or :element, got " (pr-str row))
                            s)]

                    :else
                    (concat
                     (when (and has-region?
                                (not (and (string? (:region row))
                                          (loader/known-intent? intents (:region row)))))
                       [(issue :expectations/unknown-region
                               (str "cell row names unknown region " (pr-str (:region row))
                                    " (known intents: " (pr-str (vec (sort (:intents intents)))) ")")
                               s {:region (:region row)})])
                     ;; sl-s6lj: a page row that could never run is a planning
                     ;; error, not a silently inert line
                     (when (and has-region? (string? (:region row))
                                (loader/known-intent? intents (:region row)))
                       (let [r (:region row)
                             nc (when (map? (:not-checked data)) (:not-checked data))
                             allowed (when (map? (:allowed data)) (:allowed data))]
                         (cond
                           (contains? nc r)
                           [(issue :expectations/inert-row
                                   (str "cell row denies at " r ", but " r " is declared not checked"
                                        (when-let [l (get (edn-lines/entry-lines (:content loaded) (:indexed loaded) [:not-checked]) r)]
                                          (str " (:not-checked, line " l ")"))
                                        ": the row can never run — drop one of the two")
                                   s {:region r})]
                           (and allowed (not (contains? allowed r)))
                           [(issue :expectations/inert-row
                                   (str "cell row denies at " r ", but :allowed never mentions " r
                                        ", so no check is planned there: add " r
                                        " to :allowed (who may reach it), or drop the row")
                                   s {:region r})])))
                     (when has-element?
                       (if-let [p (element-problem (:element row) intents web-ifaces)]
                         [(issue :expectations/unknown-element
                                 (str "cell row :element " (pr-str (:element row)) ": " p)
                                 s {:element (:element row)})]
                         ;; sl-lmdi (c): a control is looked for on its own
                         ;; page; one declared not checked is never visited
                         (let [r (control-region (:element row))
                               nc (when (map? (:not-checked data)) (:not-checked data))]
                           (when (contains? nc r)
                             [(issue :expectations/inert-row
                                     (str "cell row refuses the control " (:element row) ", but " r
                                          " is declared not checked"
                                          (when-let [l (get (edn-lines/entry-lines (:content loaded) (:indexed loaded) [:not-checked]) r)]
                                            (str " (:not-checked, line " l ")"))
                                          ": the row can never run — drop one of the two")
                                     s {:element (:element row) :region r})]))))
                     (if (and (set? (:subject row)) (empty? (:subject row)))
                       [(issue :expectations/bad-row
                               "cell row :subject is a subject type or a non-empty set of them, got #{}"
                               s)]
                       (for [t (row-subjects row)
                             :when (not (contains? (subject-types glossary) t))]
                         (issue :expectations/unknown-subject
                                (str "cell row names " (pr-str t)
                                     ", not a subject TYPE in the subjects glossary (known: "
                                     (pr-str (vec (sort-by str (subject-types glossary)))) ")")
                                s {:subject t})))
                     (cond
                       (= :allowed (:expect row))
                       [(allowed-is-declared "cell row"
                                             (str "put " (pr-str (or (:region row) (:element row))) " "
                                                  (pr-str (if (set? (:subject row)) (:subject row) (hash-set (:subject row))))
                                                  " there")
                                             s)]
                       (not (expect-value? (:expect row)))
                       [(issue :expectations/bad-row
                               (str "cell row :expect must be a class keyword or a set of classes, got "
                                    (pr-str (:expect row)))
                               s)]
                       :else
                       (for [c (expect-classes (:expect row))
                             :let [i (cond
                                       (not (contains? class-names c))
                                       (issue :expectations/unknown-class
                                              (str "cell row names undeclared class " (pr-str c)) s {:class c}))]
                             :when i]
                         i))
                     (when (and (contains? row :interface)
                                (not (some #{(:interface row)} web-ifaces)))
                       [(issue :expectations/unknown-interface
                               (str "cell row :interface " (pr-str (:interface row))
                                    " is not a configured :web interface (known: " (pr-str web-ifaces) ")")
                               s {:interface (:interface row)})])
                     (when (and (contains? row :object) (some? (:object row)))
                       [(issue :expectations/bad-row
                               ":object is reserved for the object axis and must be nil (or absent) in this release"
                               s)])))))
              (map-indexed vector rows)))
            ;; Duplicate identity: (region-or-element, subject TYPE, interface)
            ;; — a set subject is one identity per member; a row with no
            ;; :interface covers every web instance, so it collides with
            ;; every explicit one for the same place/type.
            identities (for [[i row] (map-indexed vector rows)
                             :when (and (map? row) (not= (contains? row :region) (contains? row :element)))
                             t (row-subjects row)]
                         [i (if (contains? row :region)
                              [:region (:region row)]
                              [:element (:element row)])
                          t
                          (:interface row)])
            dup-issues
            (->> identities
                 (group-by (fn [[_ place subj _]] [place subj]))
                 (mapcat (fn [[[place subj] group]]
                           (let [ifaces (map #(nth % 3) group)
                                 clash? (or (> (count group) (count (set ifaces)))
                                            (and (some nil? ifaces) (> (count group) 1)))]
                             (when clash?
                               (let [[first-i & more] (distinct (map first group))]
                                 (for [i more]
                                   (issue :expectations/duplicate-cell
                                          (str "cell row for " (pr-str (second place)) " × " (pr-str subj)
                                               " repeats the row at line "
                                               (or (:line (site loaded [:cells first-i])) "?")
                                               " — one row per cell")
                                          (site loaded [:cells i])
                                          {:place place :subject subj})))))))
                 vec)]
        (into per-row dup-issues)))))

;; -----------------------------------------------------------------------------
;; Subject sessions (R6 — new glossary data, validated here because the
;; checks need the macro registry and the interface set)
;; -----------------------------------------------------------------------------

(defn- subject-def-site [glossary subj]
  (or (get-in glossary [:def-sites :subjects subj])
      (when-let [f (get-in glossary [:sources :subjects])] {:file (str f)})
      {}))

(def ^:private flat-session-keys
  "The pre-S10 spellings at the top of `:session` — each one is now the
   flat-form error."
  #{:auth :instance :wears})

(defn- persona-wears?
  "Does any persona of the type carry its own `:wears`? (Both the authored
   persona maps and the normalized `:instance-meta` — the matrix reads
   neither.)"
  [entry]
  (boolean (or (some #(and (map? %) (:wears %)) (:instances entry))
               (some :wears (vals (or (:instance-meta entry) {}))))))

(defn- auth-issues
  "The `:auth` value of one per-interface session: `:none`, `{:macro s}`,
   `{:fn qualified-symbol}` or `:costume` (S9). Returns message strings."
  [auth entry {:keys [macro-registry macros-enabled?]}]
  (cond
    (= :none auth) nil
    (= :costume auth)
    (when-not (contains? entry :wears)
      [(str ":auth :costume says the profile the type wears is already logged in, but the"
            " type wears nothing — add :wears <costume> on the type"
            (when (persona-wears? entry)
              " (the matrix reads the type's :wears only; a persona's :wears does not count)"))])
    (and (map? auth) (contains? auth :macro))
    (cond
      (not (string? (:macro auth)))
      [(str ":auth {:macro …} takes the macro's name string, got " (pr-str (:macro auth)))]
      (not macros-enabled?)
      [(str ":auth {:macro " (pr-str (:macro auth)) "} needs macros enabled ([:runner :macros :enabled? true]) — nobody can run this recipe")]
      (not (contains? (or macro-registry {}) (:macro auth)))
      [(str ":auth names macro " (pr-str (:macro auth)) ", not in the loaded registry (known: "
            (pr-str (vec (sort (keys (or macro-registry {}))))) ")")]
      :else nil)
    (and (map? auth) (contains? auth :fn))
    (when-not (qualified-symbol? (:fn auth))
      [(str ":auth {:fn …} takes a qualified symbol (my.ns/login), got " (pr-str (:fn auth)))])
    :else
    [(str ":auth is :none, {:macro \"name\"}, {:fn my.ns/login} or :costume, got " (pr-str auth))]))

(defn- interface-session-issues
  "One `:session` entry `k → v` (S10): `k` names a configured interface
   instance or a type (its default instance); `v` is `{:auth …}`. Returns
   message strings."
  [k v entry {:keys [interfaces costumes] :as ctx}]
  (let [known (fn [] (str "configured instances " (pr-str (vec (sort (keys (or interfaces {})))))
                          ", types " (pr-str (vec (sort (distinct (keep :type (vals (or interfaces {})))))))))
        {:keys [instance ambiguous]} (config/instance-named interfaces k)]
    (cond
      ambiguous
      [(str "key " (pr-str k) " is an interface type with " (count ambiguous) " configured instances "
            (pr-str ambiguous) " and none is named " (pr-str k) " — name the instance")]
      (nil? instance)
      [(str "key " (pr-str k) " names no configured interface instance or type (" (known) ")")]
      (not (map? v))
      [(str (pr-str k) " must be a map {:auth …}, got " (pr-str v))]
      :else
      (concat
       (when-let [extra (seq (set/difference (set (keys v)) #{:auth}))]
         [(str (pr-str k) " has unknown key(s) " (pr-str (vec (sort-by pr-str extra)))
               " — :auth only (the key IS the instance; :wears stays on the type)")])
       (if (contains? v :auth)
         (map #(str (pr-str k) " " %) (auth-issues (:auth v) entry ctx))
         [(str (pr-str k) " declares no :auth — :none, {:macro \"name\"}, {:fn my.ns/login} or :costume")])
       ;; S9 + Q3: a declared costume belongs to one instance; a session
       ;; elsewhere cannot be logged in by it.
       (let [worn (:wears entry)
             declared (get-in costumes [worn :interface])]
         (when (and (= :costume (:auth v)) declared (not= declared instance))
           [(str (pr-str k) " :auth :costume wears " (pr-str worn) ", declared for instance "
                 (pr-str declared) " in :costumes — the " (pr-str instance)
                 " session cannot be logged in by it")]))))))

(defn- not-checked-issues
  "S20 (sl-tf6n): `:not-checked {\"Page\" \"reason\"}` names pages no check
   is planned for, with the reason in source. Every key a declared intent,
   every reason a non-blank string, and no page under both `:allowed` and
   `:not-checked` — a page is checked or declared not checked, not both."
  [{:keys [data indexed path] :as loaded} {:keys [intents]}]
  (let [nc (:not-checked data)]
    (cond
      (not (contains? data :not-checked)) []
      (not (map? nc))
      [(issue :expectations/bad-row
              (str ":not-checked must be a map of page → reason (a string), got " (pr-str nc))
              (site loaded [:not-checked]))]
      :else
      (let [lines (edn-lines/entry-lines (:content loaded) indexed [:not-checked])
            allowed-lines (edn-lines/entry-lines (:content loaded) indexed [:allowed])
            allowed (when (map? (:allowed data)) (:allowed data))]
        (into
         (vec
          (for [[page reason] nc
               :let [s (cond-> {:file path} (get lines page) (assoc :line (get lines page)))]
               i (concat
                  (when-not (and (string? page) (loader/known-intent? intents page))
                    [(issue :expectations/unknown-region
                            (str ":not-checked names unknown page " (pr-str page)
                                 " (known intents: " (pr-str (vec (sort (:intents intents)))) ")")
                            s {:region page})])
                  (when-not (and (string? reason) (not (str/blank? reason)))
                    [(issue :expectations/bad-row
                            (str ":not-checked " (pr-str page) " needs a reason — a non-blank string"
                                 " saying why no check is planned, got " (pr-str reason))
                            s {:region page})])
                  (when (and allowed (contains? allowed page))
                    [(issue :expectations/not-checked-and-allowed
                            (str (pr-str page) " is under :allowed (line " (or (get allowed-lines page) "?")
                                 ") and under :not-checked — a page is checked or declared not checked,"
                                 " not both; drop one line")
                            s {:region page})]))]
           i))
         ;; sl-lmdi (c): a control listed :allowed is looked for on its own
         ;; page; one declared not checked is never visited, so the control
         ;; could only end `not reached`
         (for [ref (keys allowed)
               :when (element-ref? ref)
               :let [r (control-region ref)]
               :when (contains? nc r)]
           (issue :expectations/control-on-not-checked-page
                  (str "control " ref " is listed under :allowed, but " r " is under :not-checked (line "
                       (or (get lines r) "?") ") — a control is looked for on its own page, which is never"
                       " visited; drop the control line or check the page")
                  (cond-> {:file path} (get allowed-lines ref) (assoc :line (get allowed-lines ref)))
                  {:element ref :region r})))))))

(defn session-issues
  "Lint every subject type's session declaration (R6, re-shaped by S9 and
   S10): `:session` is keyed by interface — a configured instance name or
   a type, which resolves to its default instance — and each value is
   `{:auth :none | {:macro \"…\"} | {:fn ns/sym} | :costume}`. `:wears`
   stays on the type and says nothing about login by itself (a layer);
   `:auth :costume` needs it. Silence (no `:session`, or `:wears` alone)
   is unprovisionable and NOT an error — counted by name in the plan.
   Errors here are declarations that cannot mean what they say:
   - the flat pre-S10 form (`:session {:auth …}` / `:instance` / `:wears`
     inside it), or `:session` not a map
   - a key that names no configured instance or type, or an ambiguous
     type (several instances, none named like the type)
   - two keys that resolve to one instance (a type and its instance's
     name, sl-lmdi)
   - a value that is not `{:auth …}`, or an `:auth` of the wrong shape
   - a `:macro` not in the loaded registry (or macros disabled)
   - `:auth :costume` on a type that wears nothing (a persona's `:wears`
     does not count: the matrix logs in as the TYPE)
   - `:auth :costume` on an instance other than the one the worn costume
     is declared for in `:costumes`."
  [glossary ctx]
  (vec
   (for [[subj entry] (:subjects glossary)
         :when (and (map? entry) (contains? entry :session))
         :let [session (:session entry)
               s (subject-def-site glossary subj)
               err (fn [msg] (issue :expectations/subject-session
                                    (str "subject " (pr-str subj) " :session " msg) s {:subject subj}))]
         i (cond
             (not (map? session))
             [(err (str "is keyed by interface — a map {:web {:auth …}}, got " (pr-str session)))]
             (some flat-session-keys (keys session))
             [(err (str "is keyed by interface (S10): write :session {:web {:auth …}} — "
                        (pr-str (vec (sort (filter flat-session-keys (keys session)))))
                        " at the top of :session is the old flat form; :instance is gone (the key IS"
                        " the instance) and :wears stays on the type"))]
             :else
             (concat
              (for [[k v] session
                    msg (interface-session-issues k v entry ctx)]
                (err msg))
              ;; sl-lmdi (a): a type name and an instance name that resolve
              ;; to one instance — the planner would keep whichever came last
              (for [[inst ks] (group-by #(:instance (config/instance-named (:interfaces ctx) %)) (keys session))
                    :when (and inst (next ks))
                    :let [ks (sort-by str ks)]]
                (err (str "keys " (str/join " and " (map pr-str ks)) " both name instance " (pr-str inst)
                          " — one session per instance; drop one")))))]
     i)))

;; -----------------------------------------------------------------------------
;; Validate
;; -----------------------------------------------------------------------------

(defn- slot-name
  "The words for the slot at explain-data path `in`."
  [in data]
  (let [[a b] in]
    (case a
      :default (str ":default " (pr-str b))
      :defaults (str ":defaults " (pr-str b) " :expect")
      :cells (let [row (get-in data [:cells b])]
               (if (contains? row :element)
                 (str "cell row for " (pr-str (:element row)))
                 (str "cell row for the page " (pr-str (:region row)))))
      (pr-str in))))

(defn- class-slot-issues
  "sl-s6lj (the Chair's ruling): every slot that names a declared class
   names one of the RIGHT kind — page slots page classes, control slots
   element classes — checked by ONE spec over the whole file
   (`expectations-spec/class-slot-problems`), one issue per misfit at the
   slot's line. `owned` are classes another lint already refuses."
  [{:keys [data] :as loaded} owned]
  (vec
   (for [{:keys [in class want kind]} (xspec/class-slot-problems data)
         :when (not (contains? owned class))]
     (issue (if (= :element want) :expectations/not-an-element-class :expectations/not-a-page-class)
            (str (slot-name in data) " names " (pr-str class) ", "
                 (case kind
                   :page "whose :web signature reads a PAGE, not a control"
                   :element "whose :web signature reads a CONTROL, not a page"
                   :none "which has no :web signature, so nothing could ever match it")
                 " — "
                 (if (= :element want)
                   (str "a control's refusal class is one whose every :web alternative is an element"
                        " condition ({:element-absent true} or {:element-disabled true})")
                   (str "a page's refusal class is one whose :web signature reads the page"
                        " (:region-visible / :url-not)")))
            (site loaded in)
            {:class class}))))

(defn persona-wears-recipes
  "sl-d7ob (b), the plan-time half: every type whose session's login recipe
   (a macro) has a step acting as a persona that WEARS a costume — the run
   would make that type unprovisionable (`:costume-layer`, naming the
   persona) rather than open the costume's Chrome. Read from the macro's
   own steps (their leading `:subject`); a recipe nested in another macro
   is caught at run time. `[{:type :recipe :persona :wears}]`, in type order."
  [glossary macro-registry]
  (vec
   (distinct
    (for [[t entry] (sort-by (comp str key) (:subjects glossary))
          :when (map? entry)
          [_ v] (when (map? (:session entry)) (:session entry))
          :let [m (when (map? v) (get-in v [:auth :macro]))]
          :when (string? m)
          step (get-in macro-registry [m :macro/steps])
          :let [subj (some->> (:step/text step) (re-find #"^:([\w./-]+)\s") second keyword)
                worn (when subj (svo-glossary/costume-for-subject glossary subj))]
          :when worn]
      {:type t :recipe m :persona subj :wears worn}))))

(defn- unknown-key-issues
  "sl-jigp: every key the file does not read, at every level — the top,
   :default, :defaults rows, each class and its :signatures, each :cells
   row — read off `xspec/::file` by `spec-keys/unknown-keys`, one issue
   at the key's own line. (A signature's own keys are
   `signature-map-problem`'s.)"
  [{:keys [data] :as loaded}]
  (vec
   (for [{:keys [path key] :as p} (spec-keys/unknown-keys ::xspec/file data)]
     (issue :expectations/unknown-key
            (spec-keys/describe (if (seq path) (pr-str path) "expectations.edn") p)
            (site loaded (conj path key))
            {:path (conj path key) :key key}))))

(defn validate
  "Validate a loaded file (the `:ok` of `read-file`) against the project:
   `{:intents <loaded intents> :glossary <loaded svo glossary>
     :interfaces <config :interfaces> :macro-registry m :macros-enabled? b}`.
   Returns `{:errors [issue …] :warnings []}` — every issue carries
   `:type`, `:message` and `:def-site {:file :line?}`. Pure."
  [{:keys [data] :as loaded} {:keys [glossary] :as ctx}]
  (if-not (map? data)
    {:errors [(issue :expectations/unreadable
                     (str "expectations.edn must hold one map, got " (pr-str data))
                     (site loaded []))]
     :warnings []}
    (let [vocab (forbidden-vocabulary-issues loaded)
          unknown (unknown-key-issues loaded)
          version (let [v (:expectations/version data)]
                    (when-not (= supported-version v)
                      [(issue :expectations/bad-version
                              (str "expectations.edn needs :expectations/version " supported-version
                                   (if (contains? data :expectations/version)
                                     (str ", got " (pr-str v))
                                     " (missing)"))
                              (site loaded []))]))
          classes (class-issues loaded ctx)
          slots (class-slot-issues loaded (set (keep :class classes)))
          class-names (set (filter keyword? (keys (when (map? (:denial-classes data)) (:denial-classes data)))))
          ties (signature-tie-issues loaded)
          defaults (default-issues loaded class-names)
          per-subject (defaults-issues loaded glossary class-names)
          allowed (allowed-issues loaded ctx)
          cells (cell-issues loaded ctx class-names)
          both (when (and (empty? allowed) (empty? cells)) (allowed-and-denied-issues loaded))
          not-checked (not-checked-issues loaded ctx)
          sessions (session-issues glossary ctx)]
      {:errors (vec (concat vocab unknown version classes slots ties defaults per-subject allowed cells both
                            not-checked sessions))
       :warnings []})))

(defn format-issue
  "One stderr line: `expectations error: <message> (<file>:<line>)`."
  [{:keys [message def-site]} level]
  (str "expectations " (name level) ": " message
       (when (:file def-site)
         (str " (" (:file def-site) (when (:line def-site) (str ":" (:line def-site))) ")"))))
