(ns shiftlefter.denials.plan-view
  "The derived-denials plan as text — the stderr block `sl run --dry-run`
   prints after the ordinary plan when `sl/expectations.edn` exists
   (sl-lqhv, R8/R10; the matrix lines sl-xl0c; the recognition grade, the
   bracket markers and the two \"cannot prove\" lines sl-snuc). It LEADS
   WITH THE BOUNDS: what the matrix does not measure comes before any
   count that flatters (the Chair's third C3 correction — a green number
   over known doors must never read as \"secure\"). Then the sessions
   table (every type × instance that declares a session and how it logs
   in — plain fact, always printed, pin 5), the matrix, one line per page
   (its recognition grade, who is allowed, who is denied and how), the
   checks in session order with the proving marks, the summary
   with the allowed, denial and element counts apart and the exception
   rows beside them (E1), then the address-only pages. A type with a login
   and no proving page is a planning error before this prints (S13 as
   amended, sl-5ns1), so no line here says \"will be vacuous\".

   Pure: `lines` returns strings; the console reporter prints them."
  (:require [clojure.string :as str]
            [shiftlefter.denials.circumstance :as circumstance]
            [shiftlefter.denials.verdict :as verdict]))

(def header "derived denials (plan — nothing runs):")

(defn- names [coll]
  (if (seq coll) (str/join ", " (map verdict/type-text coll)) "none"))

(defn- pad [s n]
  (let [s (str s)]
    (if (>= (count s) n) s (str s (apply str (repeat (- n (count s)) \space))))))

(defn- on-instance
  "`member on web` — the instance is named only when the project has more
   than one web instance; with one, it is noise."
  [subject interface interfaces]
  (if (> (count interfaces) 1)
    (str (verdict/type-text subject) " on " (verdict/type-text interface))
    (verdict/type-text subject)))

(defn- not-checked-text
  "`Confirm (needs a draft; no cold door), Stuck (…)` — the page and its
   reason in source (S20), or `none`."
  [not-checked]
  (if (empty? not-checked)
    "none"
    (str/join ", " (for [{:keys [page reason]} not-checked] (str page " (" reason ")")))))

(defn- address-only-text [address-only interfaces]
  (if (empty? address-only)
    "none"
    (str/join ", " (distinct (for [{:keys [page interface]} address-only]
                               (on-instance page interface interfaces))))))

(defn bounds-entries
  "The bounds as `[[name text] …]` — the same facts `bounds-lines` prints,
   for a surface that wants key/value pairs (the JUnit suite's properties,
   R8; sl-beaw)."
  [{:keys [regions-no-door components-no-door unmeasured not-checked no-allowed-type address-only
           unprovisionable underivable-no-instance
           interfaces interface-sentence object-sentence flash-sentence circumstance scope]}]
  (into [] (remove nil?)
   [["regions-no-door" (names regions-no-door)]
    ["components-no-door" (names components-no-door)]
    ["unmeasured" (names unmeasured)]
    ["not-checked" (not-checked-text not-checked)]
    ["no-allowed-type" (names no-allowed-type)]
    ["address-only" (address-only-text address-only interfaces)]
    ["underivable-no-instance" (names underivable-no-instance)]
    ["unprovisionable" (names unprovisionable)]
    ["interface" (str interface-sentence)]
    ["object" (str object-sentence)]
    (when flash-sentence ["flashes" flash-sentence])
    ["circumstance" (circumstance/describe circumstance)]
    ["scope" (str scope)]]))

(defn bounds-lines
  [{:keys [regions-no-door components-no-door unmeasured not-checked no-allowed-type address-only
           unprovisionable underivable-no-instance
           interfaces interface-sentence object-sentence flash-sentence circumstance scope]}]
  (cond-> ["  bounds:"
           (str "    regions with no door: " (names regions-no-door))]
    (seq components-no-door)
    (conj (str "    components (no door by design): " (names components-no-door)))
    true (conj (str "    pages with a door that :allowed never mentions (UNMEASURED): " (names unmeasured)))
    ;; S20 (sl-tf6n): declared not checked, the reason in source, no warning
    true (conj (str "    pages declared not checked (reason in source): " (not-checked-text not-checked)))
    (seq no-allowed-type)
    (conj (str "    pages with no allowed type declared (every type denied): " (names no-allowed-type)))
    true (conj (str "    pages recognized by address only (cannot prove; add :landmark to the intent): "
                    (address-only-text address-only interfaces)))
    true (conj (str "    regions whose only door is parametric (no instance, no checks): " (names underivable-no-instance)))
    true (conj (str "    subjects unprovisionable: " (names unprovisionable)))
    true (conj (str "    " interface-sentence))
    true (conj (str "    " object-sentence))
    ;; sl-3z0k: what the matrix does not check — flashes
    flash-sentence (conj (str "    " flash-sentence))
    true (conj (str "    circumstance: " (circumstance/describe circumstance)))
    ;; sl-c809 (S25): the scope line, verbatim, the last bounds line on
    ;; every surface
    scope (conj (str "    " scope))))

(defn- login-text
  "How a session logs in, as plain fact (pin 5): anonymous · macro · fn ·
   costume <name>; a worn costume beside a recipe reads `macro, wears <name>`."
  [{:keys [auth wears]}]
  (cond
    (= :costume auth) (str "costume " (if wears (name wears) "?"))
    :else (str (cond (= :none auth) "anonymous"
                     (and (map? auth) (contains? auth :macro)) "macro"
                     (and (map? auth) (contains? auth :fn)) "fn"
                     :else (pr-str auth))
               (when wears (str ", wears " (name wears))))))

(defn session-lines
  "The sessions table (pin 5): always printed, one row per type × instance
   that declares a session, never a warning. Unprovisionable types keep
   their bounds line."
  [rows]
  (into ["  sessions (type · instance · login):"]
        (if (empty? rows)
          ["    none"]
          (let [w-type (apply max 8 (map #(count (verdict/type-text (:subject %))) rows))
                w-inst (apply max 8 (map #(count (verdict/type-text (:interface %))) rows))]
            (for [{:keys [subject interface] :as row} rows]
              (str "    " (pad (verdict/type-text subject) w-type) "  " (pad (verdict/type-text interface) w-inst) "  "
                   (login-text row)))))))

(defn- expected-text [expected]
  (if (set? expected)
    (str "#{" (str/join " " (map pr-str (sort-by str expected))) "}")
    (pr-str expected)))

(defn- denied-text [denied]
  (if (empty? denied)
    ""
    (let [repeated (->> denied (map :subject) frequencies (filter #(> (val %) 1)) (map key) set)]
      (str "denied "
           (str/join ", "
                     (for [{:keys [subject expected interface]} denied]
                       (str (verdict/type-text subject) " " (expected-text expected)
                            (when (contains? repeated subject) (str " (" (verdict/type-text interface) ")")))))))))

(defn- recognition-text [recognition]
  (if (= :landmark recognition) "landmark" "address-only"))

(defn matrix-lines
  "One line per page, then one per control (S18, sl-ilq3) — a control's
   recognition column reads `control`, its allowed set is who is SHOWN it."
  [matrix]
  (into ["  matrix (page/control · recognition · allowed · denied):"]
        (if (empty? matrix)
          ["    none"]
          (for [{:keys [page recognition control? any? allowed denied]} matrix
                :let [allowed-text (str (if control? "shown to " "allowed ")
                                        (cond any? (str "any (" (names allowed) ")")
                                              (empty? allowed) "none"
                                              :else (names allowed)))]]
            (str "    " (pad page 16) " " (pad (if control? "control" (recognition-text recognition)) 13) " "
                 (if (seq denied)
                   (str (pad allowed-text 34) " " (denied-text denied))
                   allowed-text))))))

(defn- proves-text [{:keys [proves revisit]}]
  (case proves
    :first "  [proves first]"
    :last (if revisit "  [proves last, again]" "  [proves last]")
    ""))

(defn check-lines
  "The plan's checks, one line each. `gaps` (the plan's `:gaps`) marks a
   check `[subject unprovisionable]` when its (type, instance) is a gap —
   the same test the bounds and the summary count by (sl-lmdi b)."
  [cells gaps]
  (let [gap? (set (for [{:keys [subject interfaces]} gaps i interfaces] [subject i]))]
   (into ["  checks (page/element · subject · door · expected), in session order:"]
        (if (empty? cells)
          ["    none"]
          (for [{:keys [cell door expected on-page] :as c} cells]
            (str "    " (pad (or (:element cell) (:region cell)) 16) " "
                 (pad (verdict/type-text (:subject cell)) 8) " "
                 (pad (if (= :presence (:door cell))
                        ;; sl-5ns1 (S19 as asked): the page the control is
                        ;; looked for on.
                        (str "presence on " (or on-page "<no page>"))
                        (str "direct " (:path door)))
                      20) " "
                 (expected-text expected)
                 ;; sl-pr19: a costume or a costume layer is unprovisionable
                 ;; in this release too, said on its checks as for no login
                 (when (gap? [(:subject cell) (:interface cell)])
                   "  [subject unprovisionable]")
                 (proves-text c)))))))

(defn summary-line
  [{:keys [allowed-checks denial-checks element-checks control-shown-checks exception-cells unmeasured
           underivable-no-instance unprovisionable address-only-pages]}]
  (str "  summary: allowed checks " allowed-checks
       " · denial checks " denial-checks
       " · control checks " element-checks
       " (" (or control-shown-checks 0) " shown, " (- element-checks (or control-shown-checks 0)) " refused)"
       " · exception rows " exception-cells
       " · unmeasured " unmeasured
       " · no-instance " underivable-no-instance
       " · unprovisionable " unprovisionable
       " · address-only pages " address-only-pages))

(def costume-arrives
  "sl-pr19: where the costume layer is — the clause every costume gap ends on."
  "the costume layer arrives in 0.5.9")

(defn gap-text
  "sl-pr19 (Chair 11-21 11:05): one gap known before the run, in the one
   wording every surface uses — the planning warning, the console summary
   (dry and live), the HTML report: `3 checks not run: :reviewer wears a
   costume (:reviewer-jacket); the costume layer arrives in 0.5.9`. A gap
   is an entry of the plan's `:gaps` (`planner/gaps`)."
  [{:keys [subject kind checks wears recipe persona]}]
  (str checks (if (= 1 checks) " check" " checks") " not run: "
       (case kind
         :costume (str (pr-str subject) " logs in by costume (:auth :costume); " costume-arrives)
         :costume-layer (if persona
                          (str (pr-str subject) "'s login recipe " (pr-str recipe) " acts as " (pr-str persona)
                               ", who wears " (pr-str wears) "; " costume-arrives)
                          (str (pr-str subject) " wears a costume (" (pr-str wears) "); " costume-arrives))
         :no-session (str (pr-str subject) " declares no login; give it a :session with an :auth"
                          " ({:macro \"…\"}, {:fn ns/login} or :none)"))))

(defn gap-lines
  "The plan's gaps, one indented line each (both summaries)."
  [gaps]
  (mapv #(str "  " (gap-text %)) gaps))

(defn warning-lines [warnings]
  (vec (for [{:keys [message def-site]} warnings]
         (str "expectations warning: " message
              (when (:file def-site)
                (str " (" (:file def-site) (when (:line def-site) (str ":" (:line def-site))) ")"))))))

(defn lines
  "The whole block, in order: header, bounds, sessions, matrix, checks,
   summary, the known gaps (sl-pr19), then the planner's warnings as
   their own stderr lines."
  [{:keys [bounds session-rows matrix cells summary gaps warnings]}]
  (-> [header]
      (into (bounds-lines bounds))
      (into (session-lines session-rows))
      (into (matrix-lines matrix))
      (into (check-lines cells gaps))
      (conj (summary-line summary))
      ;; sl-pr19: the checks a known gap costs, under the summary
      (into (gap-lines gaps))
      (into (warning-lines warnings))))
