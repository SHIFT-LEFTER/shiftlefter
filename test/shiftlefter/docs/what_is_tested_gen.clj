(ns shiftlefter.docs.what-is-tested-gen
  "Fills the generated regions of docs/WHAT-IS-TESTED.md (sl-gq69).

   The page is hand-written Markdown with marked regions —

     <!-- gen:NAME -->
     ...replaced wholesale...
     <!-- /gen:NAME -->

   — whose contents are rendered from the vars that the tests assert against:
   the locator playground's cases and matrix (`shiftlefter.demo.fixture.playground`)
   and the compliance corpus pin (`shiftlefter.gherkin.compliance/corpus-snapshot`).
   Numbers on the page are therefore never typed; `bin/gen-what-is-tested`
   refills them and `what-is-tested-gen-test` fails while the committed file
   is stale (the examples_gen drift-guard pattern, kept on the test classpath
   so nothing ships in the jar)."
  (:require [clojure.string :as str]
            [shiftlefter.demo.fixture.playground :as pg]
            [shiftlefter.demo.fixture.playground.common :as c]
            [shiftlefter.gherkin.compliance :as compliance]))

(def page-path "docs/WHAT-IS-TESTED.md")

;; -----------------------------------------------------------------------------
;; Renderers — one per region, pure functions of the data
;; -----------------------------------------------------------------------------

(def ^:private support-order [:supported :planned :unsupported :incidental])
(def ^:private page-order [:locators :elements :nesting :wild])

(defn- by-support [cases] (group-by :support cases))

(defn- slug-tail
  "`locators.submit.testid` → `submit.testid`; the page prefix is the column."
  [case-slug]
  (str/replace-first case-slug #"^[a-z]+\." ""))

(defn matrix-counts
  "Support value | meaning | cases, one row per value, plus the total."
  [cases vocabulary]
  (let [groups (by-support cases)]
    (str "| Support | Meaning | Cases |\n|---|---|---|\n"
         (str/join "\n" (for [k support-order]
                          (str "| `" (name k) "` | " (get vocabulary k) " | " (count (get groups k)) " |")))
         "\n\nTotal: " (count cases) " cases across " (count page-order) " pages.")))

(defn- supported-line [page-cases]
  (let [strategies (->> page-cases (map :strategy) distinct (map name) sort)]
    (str (count page-cases) " cases — strategies: " (str/join ", " strategies))))

(defn- listed-line [page-cases]
  (str/join ", "
            (for [{:keys [case ref]} page-cases]
              (str "`" (slug-tail case) "`" (when ref (str " (" ref ")"))))))

(defn matrix-buckets
  "What each bucket holds, per page: supported as counts and strategies,
   every other bucket as the case slugs (with the bead ref for planned)."
  [cases]
  (let [groups (by-support cases)]
    (str/join "\n"
              (for [k support-order
                    :let [bucket (get groups k)
                          pages (group-by :page bucket)]]
                (str "- **" (name k) "** (" (count bucket) ")\n"
                     (str/join "\n"
                               (for [p page-order :when (seq (get pages p))]
                                 (str "  - " (name p) ": "
                                      (if (= k :supported)
                                        (supported-line (get pages p))
                                        (listed-line (get pages p)))))))))))

(defn survival
  "The locators page's declared survival table: one row per case, one column
   per change (`:none` omitted — everything survives no change)."
  [cases changes]
  (let [cols (remove #{:none} changes)
        rows (filter #(= :locators (:page %)) cases)]
    (str "| Case | Support | " (str/join " | " (map name cols)) " |\n"
         "|---|---|" (str/join (repeat (count cols) "---|")) "\n"
         (str/join "\n"
                   (for [{:keys [case support survives]} rows]
                     (str "| `" (slug-tail case) "` | " (name support) " | "
                          (str/join " | " (for [ch cols] (if (contains? survives ch) "survives" "breaks")))
                          " |"))))))

(defn corpus-pin
  "The pinned cucumber/gherkin commit the compliance suite runs against."
  [snapshot upstream]
  (str "- Upstream: `" upstream "`\n"
       "- Pinned commit: `" snapshot "` (the tag `v42.0.1`; `shiftlefter.gherkin.compliance/corpus-snapshot`)\n"
       "- Fetched into: `compliance/gherkin` (gitignored; the clone's own `testdata/` is read in place, no copy is made)"))

(defn regions
  "Region name → rendered Markdown, from the live vars."
  []
  (let [cases pg/cases
        vocabulary (get-in pg/matrix [:vocabulary :support])]
    {"matrix-counts"  (matrix-counts cases vocabulary)
     "matrix-buckets" (matrix-buckets cases)
     "survival"       (survival cases c/changes)
     "corpus-pin"     (corpus-pin compliance/corpus-snapshot @#'compliance/corpus-upstream)}))

;; -----------------------------------------------------------------------------
;; Filling
;; -----------------------------------------------------------------------------

(defn region-names
  "Every `<!-- gen:NAME -->` opener in `md`, in order."
  [md]
  (mapv second (re-seq #"<!-- gen:([a-z-]+) -->" md)))

(defn fill
  "Replace the body of every marked region in `md` with its rendering.
   Throws when the page names a region no renderer knows, so a typo in a
   marker is loud rather than silently left stale."
  ([md] (fill md (regions)))
  ([md rendered]
   (doseq [nm (region-names md)]
     (when-not (contains? rendered nm)
       (throw (ex-info (str "docs/WHAT-IS-TESTED.md names an unknown region: " nm)
                       {:region nm :known (keys rendered)}))))
   (reduce (fn [acc [nm body]]
             (let [pat (re-pattern (str "(?s)(<!-- gen:" nm " -->).*?(<!-- /gen:" nm " -->)"))]
               (str/replace acc pat (fn [[_ open close]] (str open "\n" body "\n" close)))))
           md
           rendered)))

(defn write!
  "`clojure -X:test shiftlefter.docs.what-is-tested-gen/write!` — refill the
   page in place (bin/gen-what-is-tested wraps this)."
  [{:keys [path] :or {path page-path}}]
  (let [before (slurp path)
        after (fill before)]
    (spit path after)
    (println (if (= before after)
               (str path " already current")
               (str "Refilled " path)))))
