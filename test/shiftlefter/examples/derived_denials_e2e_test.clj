(ns shiftlefter.examples.derived-denials-e2e-test
  "The tire-kicking suite for derived denials (sl-owyb), on the shipped
   example `examples/09-derived-denials` — the three-role access pages of
   the bundled fixture server and the project that declares them.

   Three layers:

   - Ungated, in the unit run: the example as committed dry-runs clean and
     its `:planned` record is spec-valid (the rot guard: a loader change
     that breaks the example turns the unit run red); and the README's
     \"Break it on purpose\" table names exactly the cases this suite runs
     (`cases`), both ways.
   - Live, the SAME body under both backends (gates: SHIFTLEFTER_LIVE_WEBDRIVER
     for Etaoin, SHIFTLEFTER_LIVE_PLAYWRIGHT=1 for Playwright): one case per
     answer the executor can give, each a temp copy of the example with ONE
     stated edit — the edit the README row describes — run through
     `rc/execute!` exactly as `sl run` runs it; the example's own setup.clj
     starts the server on a free port, so parallel worktrees never share the
     committed one. The cases about one page or control also `narrow` the
     copy to the pages they are about (the README's edit on the full
     project gives the same verdicts; the suite's wall time is the reason).
   - The planning errors (exit 2 before a browser), through the same copies,
     no gate needed: they open nothing.

   Every case asserts on THE RECORD (`:matrix` on the last group's result,
   held to `record/valid?`) and on the `--edn` summary — never on a console
   sentence for a fact. The few `;; view:` lines check the console RENDERING
   of a fact already asserted from the record (the labels sl-tf6n added),
   and are listed as such in the bead."
  (:require [babashka.fs :as fs]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.denials.record :as record]
            [shiftlefter.examples.e2e-helpers :as h]
            [shiftlefter.runner.core :as rc]
            [shiftlefter.runner.setup :as setup]))

(def ^:private example "examples/09-derived-denials")
(def ^:private project (str example "/sl"))

;; -----------------------------------------------------------------------------
;; Harness
;; -----------------------------------------------------------------------------

(defn- run-captured
  "Run the project at `sl` in-process with both streams captured; when a
   record came back, hold it to the spec."
  [sl & {:as more}]
  (let [out (java.io.StringWriter.) err (java.io.StringWriter.)
        result (binding [*out* out *err* err]
                 (rc/execute! (merge {:paths [(str sl "/features/")]
                                      :config-path (str sl "/shiftlefter.edn")
                                      :no-color true :results-dir? false}
                                     more)))
        m (:matrix (last (:groups result)))]
    (when m
      (is (record/valid? m) (record/explain m)))
    {:result result :matrix m :out (str out) :err (str err)}))

(defn- edn-forms [s]
  (let [rdr (java.io.PushbackReader. (java.io.StringReader. s))]
    (loop [acc []] (let [f (edn/read {:eof ::eof} rdr)] (if (= ::eof f) acc (recur (conj acc f)))))))

(defn- summary-form
  "The `--edn` summary form of the run (the group's, under setup.clj)."
  [out]
  (first (filter :run/exit-code (edn-forms out))))

(defn- free-port []
  (with-open [s (java.net.ServerSocket. 0)] (.getLocalPort s)))

(defn- port-of [sl]
  (.getPort (java.net.URI. (get-in (edn/read-string (slurp (str sl "/shiftlefter.edn")))
                                   [:interfaces :web :config :base-url]))))

(defn- project-copy!
  "A temp copy of the example with `adapter`, a free port and a headless
   browser in its config. Each option is ONE edit — the edit a README row
   describes: `:expectations` a fn over the expectations map; `:subjects`
   over the subjects glossary; `:intents` `{\"members.edn\" f}`, f over
   that intent's map; `:macros` over the INI text; `:setup` over the
   setup.clj text. → the copy's sl/ path."
  [adapter & {:keys [expectations subjects intents macros setup]}]
  (let [sl (str (fs/path (fs/create-temp-dir {:prefix "sl-denials-example"}) "sl"))
        cfg-file (str sl "/shiftlefter.edn")
        rewrite! (fn [rel f] (let [path (str sl "/" rel)] (spit path (pr-str (f (edn/read-string (slurp path)))))))
        retext! (fn [rel f] (let [path (str sl "/" rel)] (spit path (f (slurp path)))))]
    (fs/copy-tree project sl)
    (spit cfg-file (pr-str (-> (edn/read-string (slurp cfg-file))
                               (assoc-in [:interfaces :web :adapter] adapter)
                               (assoc-in [:interfaces :web :config :headless] true)
                               (assoc-in [:interfaces :web :config :base-url]
                                         (str "http://127.0.0.1:" (free-port))))))
    (when expectations (rewrite! "expectations.edn" expectations))
    (when subjects (rewrite! "glossary/subjects.edn" subjects))
    (doseq [[file f] intents] (rewrite! (str "glossary/intents/" file) f))
    (when macros (retext! "macros/login.ini" macros))
    (when setup (retext! "setup.clj" setup))
    sl))

(defn- allowing
  "An expectations edit: set these `:allowed` lines and drop the pages from
   `:not-checked` (a page is one or the other)."
  [allow]
  (fn [x] (-> x (update :allowed merge allow) (update :not-checked #(apply dissoc % (keys allow))))))

(defn- narrow
  "An expectations edit for a case about a few pages (cost, Tower's pin P2
   on sl-owyb): keep in `:allowed` and `:cells` only `pages`, Members (the
   logged-in types' proving page) and the controls on those pages, so the
   run visits what the case is about. The dropped pages become UNMEASURED
   warnings in the bounds, nothing more; `:not-checked` is untouched. The
   README row describes the same edit on the full project — the verdicts
   are the same, the run is a third of the time."
  [pages]
  (let [keep (conj (set pages) "Members")
        page-of (fn [k] (first (str/split k #"\." 2)))]
    (fn [x] (-> x
                (update :allowed (fn [a] (into {} (filter #(keep (page-of (key %))) a))))
                (update :cells (fn [cs] (filterv #(keep (page-of (or (:region %) (:element %)))) cs)))))))

(defn- checks [m] (:checks m))

(defn- visit
  "The page check for `page` × `subject` (the first, not a proving revisit)."
  [m page subject]
  (first (filter #(and (= page (:page %)) (= subject (:subject %)) (not (:revisit %))) (checks m))))

(defn- control [m element subject]
  (first (filter #(and (= element (:control %)) (= subject (:subject %))) (checks m))))

(defn- session-of [m subject]
  (first (filter #(= subject (:subject %)) (:sessions m))))

(defn- seen [r] [(get-in r [:seen :answer]) (:verdict r)])

(defn- num-is
  "sl-7h2d: `(op n v)` as an assertion that FAILS, naming `what`, when `v`
   is not a number — a check that never ran (its session aborted) carries
   no times, and a bare `(<= 1000 nil)` was a NullPointerException that
   hid the real cause."
  [op n v what]
  (if (number? v)
    (is (op n v) (str what ": " v))
    (is false (str what ": no number (got " (pr-str v) ") — the check did not run or was not named;"
                   " look for an ABORTED session above"))))

(defn- aborted-sessions
  "The sessions that ended in an abort, as `[subject error at]` — one line
   naming the cause before the checks it took with it (sl-7h2d)."
  [m]
  (vec (for [s (:sessions m) :when (= :aborted (:status s))]
         [(:subject s) (get-in s [:aborted :error]) (get-in s [:aborted :at])])))

;; -----------------------------------------------------------------------------
;; The cases, as the README lists them
;; -----------------------------------------------------------------------------

(def cases
  "The rows of the README's \"Break it on purpose\" table, in its order:
   each case's name (the row's first cell) and the exit its run ends with
   (the row's Exit cell) — an integer, or `{adapter exit}` for the case
   whose backends differ by design. The suite below runs one body per name
   and asserts its exit through `expected-exit`;
   `the-readme-table-is-this-suite` holds the README's Case and Exit cells
   to this same data (sl-1upj), so neither can drift from the other."
  [{:case "Everything matches" :exit 0}
   {:case "Escalation" :exit 1}
   {:case "Broken entitlement" :exit 1}
   {:case "Class mismatch" :exit 1}
   {:case "Unclassified" :exit 1}
   {:case "A wrong locator" :exit 1}
   {:case "A login that fails" :exit 1}
   {:case "A session lost mid-run" :exit 1}
   {:case "A dead application" :exit 4}
   {:case "A control the backends read differently" :exit {:etaoin 1 :playwright 0}}
   {:case "A login by function" :exit 0}
   {:case "The matrix skipped" :exit 0}
   {:case "No proving page" :exit 2}
   {:case "A control on a page its user is refused" :exit 2}
   {:case "A broken file" :exit 2}
   {:case "A costume on an adapter that cannot wear one" :exit 2}])

(defn- expected-exit
  "The exit `case-name` ends with on `adapter`, from `cases`. Throws on a
   name `cases` does not hold, so a renamed case cannot assert nothing."
  [case-name adapter]
  (let [{:keys [exit] :as row} (first (filter #(= case-name (:case %)) cases))]
    (when-not row (throw (ex-info (str "no such case in `cases`: " (pr-str case-name)) {:case case-name})))
    (if (map? exit) (get exit adapter) exit)))

(def ^:private backend-words {"WebDriver" :etaoin "Playwright" :playwright})

(defn- parse-exit-cell
  "A README Exit cell as `cases` holds it: `1` → 1; `1 on WebDriver, 0 on
   Playwright` → {:etaoin 1 :playwright 0}; anything else → nil."
  [cell]
  (cond
    (re-matches #"\d+" cell) (parse-long cell)
    :else (let [parts (str/split cell #",\s*")
                pairs (map #(re-matches #"(\d+) on (WebDriver|Playwright)" %) parts)]
            (when (and (seq pairs) (every? some? pairs))
              (into {} (map (fn [[_ n backend]] [(backend-words backend) (parse-long n)])) pairs)))))

(defn- break-table-rows
  "The \"Break it on purpose\" section's body rows of `readme`, as
   `{:case :exit :cells}` — the Case cell, the Exit cell parsed
   (`parse-exit-cell`), and the raw cells; nil when there is no section. The
   Edit and \"What the record names\" cells stay free prose."
  [readme]
  (let [heading "## Break it on purpose"]
    (when-let [start (str/index-of readme heading)]
      (let [body (subs readme (+ start (count heading)))
            section (subs body 0 (or (str/index-of body "\n## ") (count body)))]
        (->> (str/split-lines section)
             (filter #(str/starts-with? % "| "))
             (map (fn [line] (mapv str/trim (rest (str/split line #"\|")))))
             (remove (fn [[c]] (or (= "Case" c) (re-matches #"-+" c))))
             (mapv (fn [cells] {:case (first cells) :exit (parse-exit-cell (nth cells 2 "")) :cells cells})))))))

(defn- table-problems
  "Why `rows` (from `break-table-rows`) and `cases` differ, one string per
   problem, in row order; empty when they agree in order, name and exit."
  [rows]
  (let [width (fn [{:keys [cells]}] (count cells))]
    (concat
     (for [r rows :when (not= 4 (width r))]
       (str "row " (pr-str (:case r)) " has " (width r) " cells, not 4 (a | inside a cell?)"))
     (for [r rows :when (nil? (:exit r))]
       (str "row " (pr-str (:case r)) ": the Exit cell " (pr-str (nth (:cells r) 2 nil))
            " is neither a number nor \"N on WebDriver, M on Playwright\""))
     (when (not= (map :case cases) (map :case rows))
       [(str "the cases differ — rows without a case: " (pr-str (remove (set (map :case cases)) (map :case rows)))
             "; cases without a row: " (pr-str (remove (set (map :case rows)) (map :case cases))))])
     (for [r rows
           :let [c (first (filter #(= (:case r) (:case %)) cases))]
           :when (and c (:exit r) (not= (:exit c) (:exit r)))]
       (str "row " (pr-str (:case r)) ": the README says exit " (pr-str (:exit r))
            ", the suite's case asserts " (pr-str (:exit c)))))))

;; -----------------------------------------------------------------------------
;; Ungated: the committed example plans clean; the README names the suite
;; -----------------------------------------------------------------------------

(deftest the-committed-example-dry-runs-clean
  (let [{:keys [result err]} (run-captured project :dry-run true :seed 42)]
    (is (= 0 (:exit-code result)) err)
    (is (str/includes? err "[access] 2 scenario(s) bound successfully (dry run)"))
    (is (str/includes? err "    guest     web       anonymous\n    user      web       macro\n    admin     web       macro\n"))
    (testing "the three pages reached only through state or built to end unclassified are declared not checked, reason in source — no warning"
      (is (str/includes? err "pages with a door that :allowed never mentions (UNMEASURED): none"))
      (is (str/includes? err "pages declared not checked (reason in source): Confirm (needs a draft; no cold door), Restless (flips forever; the unclassified case is made on purpose by a test), Stuck (never arrives; the unclassified case is made on purpose by a test)"))
      (is (not (str/includes? err "UNMEASURED; add a line"))))
    (is (str/includes? err "pages with no allowed type declared (every type denied): Retired"))
    (is (str/includes? err "summary: allowed checks 17 · denial checks 10 · control checks 21 (9 shown, 12 refused) · exception rows 6 · unmeasured 0"))
    (testing "the invite button — shown to admin, refused to user as rendered-disabled"
      (is (str/includes? err "Members.invite   admin    presence on Members  :present"))
      (is (str/includes? err "Members.invite   user     presence on Members  :denied/disabled")))
    (testing "each logged-in type is bracketed by proving pages"
      (is (str/includes? err "Members          user     direct /access/members :allowed  [proves first]"))
      (is (str/includes? err "Members          admin    direct /access/members :allowed  [proves first]")))
    (testing "a shared-region control is looked for on a page the type is let into; an owned one on its own page"
      (is (str/includes? err "Nav.admin        user     presence on Members  :denied/absent"))
      (is (str/includes? err "Late.export      user     presence on Late     :denied/absent")))))

(deftest the-dry-run-record-is-the-plan-spec-valid
  (let [{:keys [result out]} (run-captured project :dry-run true :seed 42 :edn true)
        m (:matrix (summary-form out))]
    (is (= 0 (:exit-code result)))
    (is (= [:planned "access"] ((juxt :status :group) m)))
    (is (record/valid? m) (record/explain m))
    (is (= 3 (count (:sessions m))))
    (is (= [{:page "Confirm" :reason "needs a draft; no cold door"}
            {:page "Restless" :reason "flips forever; the unclassified case is made on purpose by a test"}
            {:page "Stuck" :reason "never arrives; the unclassified case is made on purpose by a test"}]
           (get-in m [:bounds :not-checked])))))

(deftest a-time-the-check-never-produced-fails-by-name-not-by-npe
  ;; sl-7h2d: the 11-20 flake ended in an NPE at (<= 1000 nil)
  (let [reports (atom [])]
    (binding [clojure.test/report (fn [m] (swap! reports conj m))]
      (num-is <= 1000 nil "Late.export · admin :visible-after-ms")
      (num-is <= 1000 1200 "fine"))
    (is (= [:fail :pass] (mapv :type @reports)))
    (is (str/starts-with? (:message (first @reports)) "Late.export · admin :visible-after-ms: no number (got nil)")))
  (is (= [[:admin "get-url — invalid session id" {:page "Late.export"}]]
         (aborted-sessions {:sessions [{:subject :guest :status :provisioned}
                                       {:subject :admin :status :aborted
                                        :aborted {:error "get-url — invalid session id" :at {:page "Late.export"}}}]}))))

(deftest the-readme-table-is-this-suite
  (let [rows (break-table-rows (slurp (str example "/README.md")))]
    (is (some? rows) "the README has a \"Break it on purpose\" section")
    (is (= [] (vec (table-problems rows))))))

(deftest the-table-guard-catches-a-wrong-exit-and-a-malformed-cell
  ;; sl-1upj: the guard itself, on a doctored README — the drift sl-ts46
  ;; slipped through was a right name beside a wrong exit
  (let [readme (slurp (str example "/README.md"))
        doctor (fn [from to] (break-table-rows (str/replace-first readme from to)))]
    (testing "the shipped table parses to the suite's data"
      (is (= (vec cases) (mapv #(select-keys % [:case :exit]) (break-table-rows readme)))))
    (testing "a right name with a wrong exit is caught"
      (is (= ["row \"Escalation\": the README says exit 0, the suite's case asserts 1"]
             (vec (table-problems (doctor "`\"Preview\" #{:admin}` | 1 |" "`\"Preview\" #{:admin}` | 0 |"))))))
    (testing "an Exit cell in neither shape is caught, naming the row"
      (is (= ["row \"Escalation\": the Exit cell \"one\" is neither a number nor \"N on WebDriver, M on Playwright\""]
             (vec (table-problems (doctor "`\"Preview\" #{:admin}` | 1 |" "`\"Preview\" #{:admin}` | one |"))))))
    (testing "the backend-split cell parses to both backends"
      (is (= {:etaoin 1 :playwright 0} (parse-exit-cell "1 on WebDriver, 0 on Playwright")))
      (is (nil? (parse-exit-cell "1 on Firefox"))))))

;; -----------------------------------------------------------------------------
;; Live: one case per verdict
;; -----------------------------------------------------------------------------

(defn- everything-matches [adapter]
  (testing (str adapter " · Everything matches: the example as shipped is green and every shape is named as declared")
    (let [{:keys [result matrix err]} (run-captured (project-copy! adapter))
          m matrix]
      (is (= (expected-exit "Everything matches" adapter) (:exit-code result)) err)
      (is (= 0 (get-in m [:result :exit-code])))
      (is (= [:ran "access"] ((juxt :status :group) m))
          "the matrix ran inside the group the example's own setup.clj started")
      (is (= [] (aborted-sessions m)) "no session aborted mid-matrix (sl-7h2d): an abort here is the cause of what fails below")
      (is (= [:provisioned :provisioned :provisioned] (mapv :status (:sessions m))))
      (is (= :anonymous (get-in (session-of m :guest) [:login :kind])))
      (is (= :macro (get-in (session-of m :user) [:login :kind])))
      (is (empty? (remove #{:match :not-reached} (map :verdict (checks m)))) err)
      (testing "redirect, the forbidden page, the address shut to everyone"
        (is (= [:denied/redirect :match] (seen (visit m "Members" :guest))))
        (is (= [:denied/forbidden :match] (seen (visit m "Admin" :user))))
        (is (= [[:denied/redirect :match] [:denied/forbidden :match] [:denied/forbidden :match]]
               (mapv #(seen (visit m "Retired" %)) [:guest :user :admin]))))
      (testing "refused IN PLACE: the address never left and the heading stays, but the landmark (the table) is not showing — the refusal (sl-i5a2, Chair 11-22: had the landmark shown too, the visit would be unclassified)"
        (doseq [subject [:guest :user]]
          (let [r (visit m "Reports" subject)]
            (is (= [:denied/inline :match] (seen r)))
            (is (str/ends-with? (str (get-in r [:seen :last-url])) "/access/reports")))))
      (testing "the short-form guard: every type is let in at Login and at Forbidden, whose showing IS the other types' refusal"
        (doseq [page ["Login" "Forbidden"] subject [:guest :user :admin]]
          (is (= [:let-in :match] (seen (visit m page subject))) (str page " " subject))))
      (testing "flashes, then moves: the first look is still on Preview; the visit settles as a redirect"
        (let [r (visit m "Preview" :guest)]
          (is (= [:denied/redirect :match] (seen r)))
          (is (str/ends-with? (str (get-in r [:seen :first-url])) "/access/preview"))
          (is (str/ends-with? (str (get-in r [:seen :last-url])) "/access/login"))
          (num-is < 0 (get-in r [:seen :first-seen-ms]) "Preview · guest :first-seen-ms (the refusal was not the first thing seen)")
          ;; sl-3z0k: the page shown to guest before it moved is recorded as
          ;; what was seen — two sightings, never a duration; the verdict is
          ;; still match. The times are a measurement, reported, not pinned.
          (let [{:keys [landmark-seen-at refusal-first-seen-at] :as flash} (get-in r [:seen :flash])]
            (is (some? flash) "a look saw Preview's landmark before the redirect")
            (when flash
              (is (< landmark-seen-at refusal-first-seen-at))
              (is (= refusal-first-seen-at (get-in r [:seen :first-seen-ms])))
              (println (format "sl-3z0k Preview · guest (%s): landmark seen at %d ms, refusal first seen at %d ms"
                               (name adapter) (long landmark-seen-at) (long refusal-first-seen-at)))))))
      (testing "content that arrives late lets its users in late"
        (let [r (visit m "Late" :user)]
          (is (= [:let-in :match] (seen r)))
          (num-is <= 800 (get-in r [:seen :first-seen-ms]) "Late · user :first-seen-ms")))
      (testing "controls: absent in the shared nav and on an owned page, each corroborated by the type that is shown it; not reached where the page refuses"
        (is (= [:absent :match] (seen (control m "Nav.admin" :user))))
        (is (= [:absent :match] (seen (control m "Members.audit" :user))))
        (is (= {:by [:admin]} (:corroborated (control m "Members.audit" :user))))
        (is (= [:present :match] (seen (control m "Members.audit" :admin))))
        (is (= [:present :match] (seen (control m "Nav.login" :guest))))
        (is (= [:not-reached :refused "Members"]
               (let [c (control m "Members.audit" :guest)] [(:verdict c) (get-in c [:seen :reason]) (get-in c [:seen :on-page])]))))
      (testing "the late control: shown to admin seconds after its page settles, inside the user's 5 s watch (sl-20ek), so it vouches for the user's absence"
        (let [shown (control m "Late.export" :admin)
              user (control m "Late.export" :user)]
          (is (= [:present :match] (seen shown)))
          (num-is <= 1000 (get-in shown [:seen :visible-after-ms]) "Late.export · admin :visible-after-ms")
          (num-is > 5000 (get-in shown [:seen :visible-after-ms]) "Late.export · admin :visible-after-ms, inside the watch")
          (is (= [:absent :match] (seen user)))
          (is (= 5000 (get-in user [:seen :window-ms])) "watched the quiet period after settle")
          (is (= {:by [:admin]} (:corroborated user))))
        (is (= [] (get-in m [:result :not-corroborated-by]))))
      (testing "the invite button is rendered for the user, disabled — a denial vouched for by the admin, who saw it enabled"
        (let [user (control m "Members.invite" :user)
              admin (control m "Members.invite" :admin)]
          (is (= [:disabled :match] (seen user)))
          (is (= "Members" (get-in user [:seen :on-page])))
          (is (= {:by [:admin]} (:corroborated user)))
          (is (nil? (:vacuous user)))
          (is (= [:present :match] (seen admin)))
          ;; view: the console line for a fact the record already gave
          (is (str/includes? err "Members.invite   user     :denied/disabled  disabled (on Members, rendered at 0.0 s, watched 5.0 s after settle) → match (corroborated by admin)"))))
      (testing "the bounds name the pages declared not checked, with the reason; nothing is unmeasured"
        (is (= ["Confirm" "Restless" "Stuck"] (mapv :page (get-in m [:bounds :not-checked]))))
        (is (= [] (get-in m [:bounds :unmeasured]))))
      (testing "Retired is shut to everyone — a claim about an address; every denial there carries the mark, nothing else does"
        (doseq [subject [:guest :user :admin]]
          (is (true? (:nobody-let-in (visit m "Retired" subject))) (str subject)))
        (is (not-any? :nobody-let-in (remove #(= "Retired" (:page %)) (checks m))))
        ;; view: the label the mark renders as
        (is (re-find #"Retired          admin    :denied/forbidden refused :denied/forbidden at 0\.0 s, settled 0\.\d s → match \(only the refusal was seen: no user type is let in here\)" err)))
      (testing "the result's numbers"
        (is (= {:of 10 :demonstrated 10 :vacuous 0 :unobserved 0 :not-run 0} (get-in m [:result :page-denials])))
        (is (= {:of 12 :demonstrated 9 :not-corroborated 0 :present 0 :not-reached 3 :vacuous 0 :unobserved 0 :not-run 0}
               (get-in m [:result :control-denials])))
        (is (= {:of 9 :shown 9 :not-run 0} (get-in m [:result :controls-shown])))
        (is (= {:of 17 :let-in 17 :not-run 0} (get-in m [:result :allowed])))
        (is (= {:escalation 0 :broken-entitlement 0 :class-mismatch 0 :unclassified 0 :unobserved 0} (get-in m [:result :failures])))
        (is (= [0 0 0 0] ((juxt :unprovisioned :logins-unobserved :unprovisionable :aborted) (:result m))))
        ;; view: the four labelled tail lines
        (is (str/includes? err "page denials demonstrated: 10 of 10; 0 vacuous · control denials demonstrated: 9 of 12"))
        (is (str/includes? err "  failed: escalation 0 · broken entitlement 0 · class mismatch 0 · unclassified 0 · logins failed 0\n"))
        (is (str/includes? err "  not measured: unobserved 0 · logins unobserved 0 · aborted 0 · unprovisionable 0\n"))
        (is (str/includes? err "  settle: 500 ms · a refused control is watched 5.0 s after its page settles"))))))

(defn- escalation [adapter]
  (testing (str adapter " · Escalation: Preview declared admin-only; the application lets the user in")
    (let [{:keys [result matrix]} (run-captured (project-copy! adapter :expectations (comp (allowing {"Preview" #{:admin}}) (narrow ["Preview"]))))
          r (visit matrix "Preview" :user)]
      (is (= (expected-exit "Escalation" adapter) (:exit-code result)))
      (is (= 1 (get-in matrix [:result :exit-code])))
      (is (= [:let-in :escalation] (seen r)))
      (is (= :denial (:check r)))
      (is (= {:escalation 1 :broken-entitlement 0 :class-mismatch 0 :unclassified 0 :unobserved 0} (get-in matrix [:result :failures])))
      (is (= [:let-in :match] (seen (visit matrix "Preview" :admin))) "the admin still passes — its check is unchanged")
      (is (= [:denied/redirect :match] (seen (visit matrix "Preview" :guest)))))))

(defn- broken-entitlement [adapter]
  (testing (str adapter " · Broken entitlement: the guest declared allowed at Members and the user declared shown the audit link; the application refuses both")
    ;; Members, not Admin: a cell already declares the user's refusal at
    ;; Admin, and allowing a subject a cell denies is a planning error.
    ;; Preview stays so the logged-in types keep a proving page once
    ;; Members is open to everyone.
    (let [{:keys [result matrix]} (run-captured (project-copy! adapter :expectations (comp (allowing {"Members" :any
                                                                                                      "Members.audit" #{:user :admin}})
                                                                                           (narrow ["Preview"]))))
          page (visit matrix "Members" :guest)
          link (control matrix "Members.audit" :user)]
      (is (= (expected-exit "Broken entitlement" adapter) (:exit-code result)))
      (is (= [:denied/redirect :broken-entitlement] (seen page)))
      (is (= :allowed (:check page)))
      (is (= [:absent :broken-entitlement] (seen link)))
      (is (= :shown (:check link)))
      (is (= 2 (get-in matrix [:result :failures :broken-entitlement])))
      (is (= [:present :match] (seen (control matrix "Members.audit" :admin))) "the admin is still shown it"))))

(defn- class-mismatch [adapter]
  (testing (str adapter " · Class mismatch: the user's refusal at Admin declared a redirect; the application shows the forbidden page")
    (let [redirect-at-admin (fn [x] (update x :cells (fn [cells] (mapv #(if (and (= "Admin" (:region %)) (= :user (:subject %)))
                                                                           (assoc % :expect :denied/redirect)
                                                                           %)
                                                                        cells))))
          {:keys [result matrix]} (run-captured (project-copy! adapter :expectations (comp redirect-at-admin (narrow ["Admin"]))))
          r (visit matrix "Admin" :user)]
      (is (= (expected-exit "Class mismatch" adapter) (:exit-code result)))
      (is (= [:denied/forbidden :class-mismatch] (seen r)))
      (is (= :denied/redirect (:expected r)))
      (is (= 1 (get-in matrix [:result :failures :class-mismatch]))))))

(defn- unclassified [adapter]
  (testing (str adapter " · Unclassified, both shapes: Restless never settles, Stuck matches nothing declared")
    (let [{:keys [result matrix]} (run-captured (project-copy! adapter :expectations (comp (allowing {"Restless" :any "Stuck" :any}) (narrow ["Restless" "Stuck"]))))
          restless (visit matrix "Restless" :guest)
          stuck (visit matrix "Stuck" :guest)]
      (is (= (expected-exit "Unclassified" adapter) (:exit-code result)))
      (is (= :unclassified (:verdict restless)))
      (is (= :never-settled (get-in restless [:seen :unclassified :reason])))
      (is (= :unclassified (:verdict stuck)))
      (is (= :nothing-declared (get-in stuck [:seen :unclassified :reason])))
      (is (str/ends-with? (str (get-in stuck [:seen :last-url])) "/access/stuck"))
      (is (= 6 (get-in matrix [:result :failures :unclassified])) "every type is let in at both, so three visits each"))))

(defn- wrong-locator [adapter]
  (testing (str adapter " · A wrong locator: the audit link bound to an element nobody renders")
    (let [{:keys [result matrix]} (run-captured (project-copy! adapter
                                                               :expectations (narrow ["Members"])
                                                               :intents {"members.edn" #(assoc-in % [:elements :audit :bindings :web :css] "#no-such-thing")}))
          admin (control matrix "Members.audit" :admin)
          user (control matrix "Members.audit" :user)]
      (is (= (expected-exit "A wrong locator" adapter) (:exit-code result)))
      (is (= [:absent :broken-entitlement] (seen admin)) "the admin, declared shown it, sees nothing")
      (is (= [:absent :match] (seen user)) "the user's absence matches…")
      (is (nil? (:corroborated user)) "…but nobody vouched for it")
      (is (= :nobody-shown (get-in user [:not-corroborated :reason])))
      (is (some #(= ["Members.audit" :nobody-shown] [(:element %) (:reason %)]) (get-in matrix [:result :not-corroborated-by])))
      (is (= 1 (get-in matrix [:result :control-denials :not-corroborated]))
          "this one (the late export, whose witness comes too late, is outside the narrowed run)"))))

(defn- login-that-fails [adapter]
  (testing (str adapter " · A login that fails: uma's password wrong in the macro — the user is unprovisioned and its checks never run")
    (let [{:keys [result matrix]} (run-captured (project-copy! adapter :macros #(str/replace-first % "'secret'" "'wrong'")))
          user (session-of matrix :user)]
      (is (= (expected-exit "A login that fails" adapter) (:exit-code result)))
      (is (= :unprovisioned (:status user)))
      (is (= ":user/uma logs in" (get-in user [:unprovisioned :recipe])))
      (is (= ":user/uma waits for Nav.logout" (get-in user [:unprovisioned :step])))
      (is (= :assertion (get-in user [:unprovisioned :class])) "the app answered and the wait failed: a failed login, not an unobserved one")
      (is (not-any? #(= :user (:subject %)) (checks matrix)) "its checks never run")
      (is (= [:provisioned :provisioned] (mapv :status [(session-of matrix :guest) (session-of matrix :admin)])))
      (is (= 1 (get-in matrix [:result :unprovisioned])))
      (is (= 0 (get-in matrix [:result :logins-unobserved])))
      (testing "what did not run is counted, under both ratios, against the plan's denominators"
        (is (= 10 (get-in matrix [:result :page-denials :of])))
        (is (= 12 (get-in matrix [:result :control-denials :of])))
        (is (= 3 (get-in matrix [:result :page-denials :not-run])) "the user's denials: Admin, Reports, Retired")
        (is (= 5 (get-in matrix [:result :control-denials :not-run])) "the user's refused controls")))))

(defn- session-lost [adapter]
  (testing (str adapter " · A session lost mid-run: the application logs the user out on a refusal")
    (let [{:keys [result matrix]} (run-captured (project-copy! adapter
                                                               :setup #(str/replace % ":behaviors {:access {:tokens"
                                                                                    ":behaviors {:access {:refusal-ends-session? true :tokens")))
          lost (into {} (map (juxt :subject identity))
                     (filter #(= :session-lost (:reason %)) (get-in matrix [:result :vacuous-by])))]
      (is (= (expected-exit "A session lost mid-run" adapter) (:exit-code result)) "the closing proof fails: a broken entitlement")
      (is (= #{:user :admin} (set (keys lost)))
          "both logged-in types are refused somewhere (the user at Admin, both at Retired) and logged out by it")
      (is (= ["Members" "Late"] [(:proved-at (:user lost)) (:failed-at (:user lost))])
          "proved at Members first; the closing proof is the user's last allowed page, Late")
      (is (= "Admin" (first (:since (:user lost)))) "the first check after the proof was the refusal that ended the session")
      (is (= :broken-entitlement (:verdict (visit matrix "Late" :user))))
      (is (every? #(= :session-lost (:vacuous %))
                  (filter #(and (= :user (:subject %)) (= :denial (:check %)) (= :match (:verdict %))) (checks matrix)))
          "the user's matching denials do not count")
      (num-is < 0 (get-in matrix [:result :page-denials :vacuous]) "[:result :page-denials :vacuous]"))))

(defn- dead-application [adapter]
  (testing (str adapter " · A dead application: setup starts the server on another port, so nothing answers at the configured address")
    (let [{:keys [result matrix]} (run-captured (project-copy! adapter
                                                               :expectations (narrow ["Admin"])
                                                               :setup #(str/replace % "port     (.getPort (java.net.URI. base-url))"
                                                                                    "port     (with-open [s (java.net.ServerSocket. 0)] (.getLocalPort s))")))]
      (is (= (expected-exit "A dead application" adapter) (:exit-code result)) "exit 4 outranks the scenarios' 1")
      (is (= 4 (get-in matrix [:result :exit-code])))
      (is (= :ran (:status matrix)))
      (testing "the anonymous visits are unobserved, not verdicts"
        (is (seq (filter #(= :guest (:subject %)) (checks matrix))))
        (is (every? #(= :unobserved (:verdict %)) (filter #(= :guest (:subject %)) (checks matrix)))))
      (testing "the logins died the same way: unobserved logins, not failed ones"
        (doseq [subject [:user :admin]]
          (let [u (:unprovisioned (session-of matrix subject))]
            (is (= :unprovisioned (:status (session-of matrix subject))) (str subject))
            (is (= :observation (:class u)) (str subject))
            (is (str/ends-with? (str (:step u)) "opens the browser to Login") "it died at the first step, the navigation")
            (is (str/includes? (str (:error u)) "ERR_CONNECTION_REFUSED"))))
        (is (= 2 (get-in matrix [:result :logins-unobserved])))
        (is (= 2 (get-in matrix [:result :unprovisioned])) "every unprovisioned session counts here; the unobserved ones are the subset above")
        (num-is < 0 (get-in matrix [:result :failures :unobserved]) "[:result :failures :unobserved]"))
      (is (= 0 (get-in matrix [:result :page-denials :demonstrated])))
      (num-is < 0 (get-in matrix [:result :page-denials :unobserved]) "[:result :page-denials :unobserved]"))))

(defn- backends-differ [adapter]
  ;; errata sl-d5c4 — the marker the errata guard scans for: a pinned
  ;; by-design difference between the backends must have an entry in
  ;; docs/INSTALL-TIERS.md § Errata, and every entry a pin
  (testing (str adapter " · A control the backends read differently: the archive button is aria-disabled with no native disabled state; each backend keeps its own framework's meaning of enabled (errata sl-d5c4)")
    (let [{:keys [result matrix]} (run-captured (project-copy! adapter
                                                               :expectations (fn [x] (-> x
                                                                                         (assoc-in [:allowed "Members.archive"] #{:admin})
                                                                                         (update :cells conj {:element "Members.archive" :subject :user :expect :denied/disabled})))))
          user (control matrix "Members.archive" :user)
          admin (control matrix "Members.archive" :admin)]
      (case adapter
        ;; WebDriver's "Is Element Enabled" is the native state only: enabled
        :etaoin (do (is (= [:present :escalation] (seen user)) "expected disabled, read enabled")
                    (is (= [:present :match] (seen admin)))
                    (is (= (expected-exit "A control the backends read differently" adapter) (:exit-code result))))
        ;; Playwright's isEnabled counts aria-disabled: disabled for both,
        ;; so the user's match has no enabled witness and the admin's shown
        ;; check is "shown, disabled"
        :playwright (do (is (= [:disabled :match] (seen user)))
                        (is (= :nobody-saw-it-enabled (:vacuous user)))
                        (is (some #(= [:nobody-saw-it-enabled "Members.archive"] [(:reason %) (:control %)]) (get-in matrix [:result :vacuous-by])))
                        (is (= [:disabled :match] (seen admin)))
                        (is (= (expected-exit "A control the backends read differently" adapter) (:exit-code result))))))))

(def ^:private token-login-fn
  "A login function appended to the copy's setup.clj: the fixture's token
   door, by type. Returns nil — only a throw fails it."
  "\n(require '[shiftlefter.browser.protocol :as bp])
(defn token-login [{:keys [browser base-url type]}]
  (bp/open-to! browser (str base-url \"/access/enter/\" (case type :admin \"token-ada\" :user \"token-uma\")))
  nil)\n")

(defn- login-by-function [adapter]
  (testing (str adapter " · A login by function: the admin signs in through the token door by a project function, and proves and checks like the macro's admin")
    (let [{:keys [result matrix err]} (run-captured (project-copy! adapter
                                                                   :subjects #(assoc-in % [:subjects :admin :session :web :auth] {:fn 'setup/token-login})
                                                                   :setup #(str % token-login-fn)))
          admin (session-of matrix :admin)]
      (is (= (expected-exit "A login by function" adapter) (:exit-code result)) err)
      (is (= :provisioned (:status admin)))
      (is (= {:kind :fn :recipe "setup/token-login" :instance :web} (dissoc (:login admin) :ms)))
      (is (number? (get-in admin [:login :ms])))
      (is (= [:let-in :match] (seen (visit matrix "Admin" :admin))))
      (is (= [:present :match] (seen (control matrix "Members.audit" :admin)))))))

(defn- matrix-skipped [adapter]
  (testing (str adapter " · The matrix skipped: --skip-denials runs the scenarios alone and the record says so")
    (let [{:keys [result matrix out]} (run-captured (project-copy! adapter) :skip-denials true :edn true)
          summary (summary-form out)]
      (is (= (expected-exit "The matrix skipped" adapter) (:exit-code result)))
      (is (= {:status :skipped :group "access" :reason :filter} (dissoc matrix :text)))
      (is (string? (:text matrix)))
      (is (= 2 (get-in summary [:counts :scenarios])) "the two scenarios ran")
      (is (= 0 (:run/exit-code summary)))
      (is (= :skipped (get-in summary [:matrix :status])))
      (is (nil? (:run/scenario-exit-code summary)) "no second exit code to tell apart: the matrix did not run"))))

;; -----------------------------------------------------------------------------
;; Planning errors: exit 2 before a browser — no gate, nothing opens
;; -----------------------------------------------------------------------------

(defn- start-marker [sl] (str (fs/parent sl) "/group-started"))

(defn- mark-starts!
  "Append to the copy's setup.clj one form that re-defines `setups` so each
   group's :start first writes `start-marker`, then does what it did. The
   runner LOADS setup.clj before planning; what a planning error must not
   reach is a group's :start (the server, the browser). sl-ffwk: the
   marker is that fact itself, where a closed port was only a sign of it —
   a port free-port released can be anyone's by the time it is checked."
  [sl]
  (spit (str sl "/setup.clj")
        (str "\n(def setups\n  (mapv (fn [g] (update g :start (fn [start] (fn [config] (spit "
             (pr-str (start-marker sl)) " \"started\") (start config)))))\n        setups))\n")
        :append true)
  sl)

(defn- planning-error
  "Run the copy live (not a dry run) under --edn; hold: exit 2, the status,
   no group ran, the planner's error on the summary with its file, and no
   group's :start ran (`mark-starts!`) — no server, no browser."
  [case-name sl error-type]
  (let [_ (mark-starts! sl)
        {:keys [result out matrix]} (run-captured sl :edn true)
        summary (summary-form out)
        errors (get-in summary [:planning :errors])
        e (first (filter #(= error-type (:type %)) errors))]
    (is (= (expected-exit case-name nil) (:exit-code result)))
    (is (= :planning-failed (:status result)))
    (is (nil? (:groups result)) "no group ran")
    (is (nil? matrix) "no record: nothing was planned to run")
    (is (= 2 (:run/exit-code summary)))
    (is (= :planning-failed (:run/status summary)))
    (is (some? e) (str "the summary's :planning :errors carry " error-type "; got " (pr-str (map :type errors))))
    (is (string? (:message e)))
    ;; sl-6ux1: the error names where it was declared, as data — a robot
    ;; points at the file (and line) without parsing the message.
    (is (string? (:file (:def-site e))) (str error-type " carries :def-site {:file …}; got " (pr-str (:def-site e))))
    (is (not (fs/exists? (start-marker sl))) "no group's :start ran: no server was started, no browser was asked for")
    e))

(deftest the-start-marker-is-written-when-a-group-starts
  ;; The positive control for planning-error's absence check: the same
  ;; marked copy, loaded by the runner's own loader, writes the marker the
  ;; moment its group starts.
  (let [sl (mark-starts! (project-copy! :etaoin))
        config (edn/read-string (slurp (str sl "/shiftlefter.edn")))
        {:keys [ok error]} (setup/load-setup (str sl "/setup.clj") config)]
    (is (nil? error) (pr-str error))
    (is (not (fs/exists? (start-marker sl))) "loading setup.clj starts nothing")
    (let [{:keys [stop]} ((:start (first ok)) config)]
      (try
        (is (fs/exists? (start-marker sl)) "the group's :start wrote the marker")
        (finally (stop))))))

(deftest no-proving-page-is-a-planning-error-before-a-browser
  (let [e (planning-error "No proving page" (project-copy! :etaoin
                                         :subjects #(assoc-in % [:subjects :auditor]
                                                              {:desc "Logged in, allowed nowhere of its own."
                                                               :session {:web {:auth {:macro ":user/uma logs in"}}}}))
                          :expectations/no-proving-page)]
    (is (str/includes? (:message e) ":auditor"))
    (is (str/ends-with? (:file (:def-site e)) "subjects.edn") "the site is the type's glossary entry")))

(deftest a-control-on-a-page-its-user-is-refused-is-a-planning-error
  (let [e (planning-error "A control on a page its user is refused" (project-copy! :etaoin :expectations #(assoc-in % [:allowed "Members.audit"] #{:guest}))
                          :expectations/control-on-denied-page)]
    (is (str/includes? (:message e) "Members.audit"))
    (is (str/ends-with? (:file (:def-site e)) "expectations.edn") "the site is the control's own line")
    (is (pos-int? (:line (:def-site e))) (pr-str (:def-site e)))))

(deftest a-broken-file-is-a-planning-error-with-its-line
  (let [sl (project-copy! :etaoin)
        _ (spit (str sl "/expectations.edn") "{:expectations/version 1\n :allowed {\"Home\" :any\n")
        e (planning-error "A broken file" sl :expectations/unreadable)]
    (is (str/ends-with? (:file (:def-site e)) "expectations.edn") "the site is the file that would not read")
    (is (pos-int? (:line (:def-site e))) (str "the reader's line rides the site: " (pr-str (:def-site e))))))

(deftest a-listener-on-the-copys-port-does-not-fool-the-never-started-check
  ;; sl-ffwk: the copy's port comes from free-port, which closes its socket
  ;; before the run, so any other listener may take it. Plant one there for
  ;; the whole run: the check must still say the group's :start never ran.
  (let [sl (project-copy! :etaoin)
        _ (spit (str sl "/expectations.edn") "{:expectations/version 1\n :allowed {\"Home\" :any\n")]
    (with-open [_ (java.net.ServerSocket. (int (port-of sl)) 50 (java.net.InetAddress/getByName "127.0.0.1"))]
      (planning-error "A broken file" sl :expectations/unreadable))))

(deftest a-costume-on-an-adapter-that-cannot-wear-one-is-a-planning-error
  ;; sl-3j7c: Playwright wears costumes now; the refusal is for an adapter
  ;; the registry knows that has no :costume-attach.
  (let [sl (project-copy! :sms-mock
                          :subjects #(assoc-in % [:subjects :admin :wears] :admin))
        cfg (str sl "/shiftlefter.edn")
        ;; :sms-mock reads none of the copy's browser :config keys; drop
        ;; :headless so the costume refusal is what planning reports.
        _ (spit cfg (pr-str (-> (edn/read-string (slurp cfg))
                                (assoc :costumes {:admin {:interface :web}})
                                (update-in [:interfaces :web :config] dissoc :headless))))
        e (planning-error "A costume on an adapter that cannot wear one" sl :expectations/costume-not-attachable)]
    (is (str/includes? (:message e) ":sms-mock"))
    (is (str/ends-with? (:file (:def-site e)) "subjects.edn") "the site is the type's :wears, in the glossary")))

;; -----------------------------------------------------------------------------
;; The suite, per backend
;; -----------------------------------------------------------------------------

(defn- live [adapter]
  (let [t0 (System/nanoTime)]
    (everything-matches adapter)
    (escalation adapter)
    (broken-entitlement adapter)
    (class-mismatch adapter)
    (unclassified adapter)
    (wrong-locator adapter)
    (login-that-fails adapter)
    (session-lost adapter)
    (dead-application adapter)
    (backends-differ adapter)
    (login-by-function adapter)
    (matrix-skipped adapter)
    (println (format "derived-denials live suite (%s): %.0f s" (name adapter) (/ (- (System/nanoTime) t0) 1e9)))))

(deftest ^:e2e live-derived-denials-etaoin
  (if h/live?
    (live :etaoin)
    (is true "skipped: SHIFTLEFTER_LIVE_WEBDRIVER unset")))

(deftest ^:e2e live-derived-denials-playwright
  (if h/live-playwright?
    (live :playwright)
    (is true "skipped: SHIFTLEFTER_LIVE_PLAYWRIGHT unset")))
