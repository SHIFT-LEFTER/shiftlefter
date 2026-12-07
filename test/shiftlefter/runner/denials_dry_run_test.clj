(ns shiftlefter.runner.denials-dry-run-test
  "sl-lqhv through the runner (re-based on the declared allowed set,
   sl-xl0c): `sl run --dry-run` on test/fixtures/denials-project prints the
   derived matrix plan on stderr AFTER the ordinary plan, leading with the
   bounds, then the matrix, the checks and the summary; `--edn` carries it
   as :matrix; a broken expectations file is exit 2 with file + line (dry
   run AND live run, before anything starts); under setup.clj the one
   matrix is the same whatever the command line narrows to (Tower pin P1,
   now by construction — the planner reads no scenario) and rides the one
   per-invocation EDN form; a project without the file prints and emits
   nothing new."
  (:require [babashka.fs :as fs]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.denials.plan-view :as plan-view]
            [shiftlefter.denials.planner :as planner]
            [shiftlefter.denials.record :as record]
            [shiftlefter.runner.core :as rc]))

(def ^:private fixture-root "test/fixtures/denials-project")

(defn- opts-for [root & {:as more}]
  (merge {:paths [(str root "/sl/features/")]
          :config-path (str root "/sl/shiftlefter.edn")
          :dry-run true :no-color true :seed 42}
         more))

(defn- run-captured [opts]
  (let [out (java.io.StringWriter.)
        err (java.io.StringWriter.)
        result (binding [*out* out *err* err]
                 (rc/execute! opts))]
    {:result result :out (str out) :err (str err)}))

(defn- edn-forms [s]
  (let [rdr (java.io.PushbackReader. (java.io.StringReader. s))]
    (loop [acc []]
      (let [f (edn/read {:eof ::eof} rdr)]
        (if (= ::eof f) acc (recur (conj acc f)))))))

(defn- line-index [text needle]
  (let [lines (str/split-lines text)]
    (first (keep-indexed (fn [i l] (when (str/includes? l needle) i)) lines))))

(defn- project-copy!
  "A temp copy of the fixture's sl/ dir; `edit` is applied to the copy's
   root path before the run (write a broken file, add setup.clj …)."
  [edit]
  (let [dir (fs/create-temp-dir {:prefix "sl-denials"})
        sl (str (fs/path dir "sl"))]
    (fs/copy-tree (str fixture-root "/sl") sl)
    (edit sl)
    (str dir)))

(deftest a-costume-on-an-interface-that-cannot-wear-one-is-exit-2-before-anything-runs
  ;; sl-tf6n, option (a) of sl-bbqb, registry-aware since sl-3j7c: the member
  ;; wears :member; with the interface's adapter one that cannot wear a
  ;; costume (:sms-mock) the plan refuses, dry run and live alike
  (let [root (project-copy! (fn [sl]
                              (let [cfg (str sl "/shiftlefter.edn")]
                                (spit cfg (pr-str (assoc-in (edn/read-string (slurp cfg)) [:interfaces :web :adapter] :sms-mock))))))
        expected "expectations error: subject :member wears costume :member on interface :web (adapter :sms-mock) — that adapter cannot wear a costume (no :costume-attach); run this type on a browser interface or drop :wears (glossary/subjects.edn:8)"]
    (testing "dry run"
      (let [{:keys [result err]} (run-captured (opts-for root))]
        (is (= 2 (:exit-code result)))
        (is (str/includes? err expected) err)
        (is (not (str/includes? err plan-view/header)) "no plan prints over a planning error")))
    (testing "live: nothing runs, scenarios included"
      (let [{:keys [result err]} (run-captured (opts-for root :dry-run false))]
        (is (= 2 (:exit-code result)))
        (is (str/includes? err expected))
        (is (not (str/includes? err "scenario(s):")))))))

;; -----------------------------------------------------------------------------
;; Console
;; -----------------------------------------------------------------------------

(deftest console-block-after-the-plan-leading-with-the-bounds
  (let [{:keys [result err]} (run-captured (opts-for fixture-root))]
    (is (= 0 (:exit-code result)))
    (let [bound (line-index err "scenario(s) bound successfully (dry run)")
          header (line-index err plan-view/header)
          bounds (line-index err "  bounds:")
          no-door (line-index err "regions with no door: Forbidden, Nav")
          sessions (line-index err "  sessions (type · instance · login):")
          matrix (line-index err "  matrix (page/control · recognition · allowed · denied):")
          checks (line-index err "  checks (page/element")
          summary (line-index err "  summary: allowed checks 7 · denial checks 5 · control checks 5 (2 shown, 3 refused) · exception rows 2 · unmeasured 1 · no-instance 1 · unprovisionable 2 · address-only pages 0")]
      (is (every? some? [bound header bounds no-door sessions matrix checks summary]) err)
      (is (< bound header bounds no-door sessions matrix checks summary) "plan line, then the matrix: bounds before anything that counts")
      (is (str/includes? err "    subjects unprovisionable: member, bot") "sl-lmdi (b): the costume type too")
      (is (str/includes? err "    pages with a door that :allowed never mentions (UNMEASURED): Reports"))
      (is (str/includes? err "    pages recognized by address only (cannot prove; add :landmark to the intent): none"))
      (is (not (str/includes? err "no proving page")) "S13 as amended: a type without proof is exit 2, never a bounds line")
      (is (str/includes? err "    regions whose only door is parametric (no instance, no checks): Article"))
      (is (str/includes? err "    web UI route guards and element presence probed; the API is not"))
      (is (str/includes? err "    object level: NOT tested"))
      (is (str/includes? err (str "    object level: NOT tested\n    " planner/flash-sentence "\n"))
          "sl-3z0k: the matrix does not check for flashes, on the dry run too")
      (is (str/includes? err "    circumstance: {:cohort :control, :feature-flags \"baseline\"} id 383c6e844ab1"))
      (is (str/includes? err (str "    circumstance: {:cohort :control, :feature-flags \"baseline\"} id 383c6e844ab1\n    " planner/scope-sentence "\n  sessions"))
          "the scope line (S25) is the last bounds line on the dry run too")
      (is (not (str/includes? err "allowed set derived")) "the planner reads no scenario")
      (is (not (str/includes? err "twin")))
      (testing "the sessions table (pin 5): plain fact, every declared type × instance"
        (is (str/includes? err "    guest     web       anonymous\n    member    web       costume member\n    admin     web       macro\n")))
      (is (str/includes? err "    Admin            landmark      allowed admin                      denied guest :denied/redirect, member :denied/forbidden, bot :denied/redirect"))
      (is (str/includes? err "    Dashboard        landmark      allowed member, admin              denied guest :denied/redirect, bot :denied/redirect"))
      (is (str/includes? err "    Login            landmark      allowed any (guest, member, admin, bot)"))
      ;; sl-ilq3 (S18): the control line in the same table
      (is (str/includes? err "    Nav.admin-link   control       shown to member, admin             denied guest :denied/absent, bot :denied/absent"))
      (is (str/includes? err "    Admin            admin    direct /admin        :allowed  [proves first]"))
      (is (str/includes? err "    Dashboard        admin    direct /dashboard    :allowed  [proves last]"))
      ;; sl-pr19: a costume login is unprovisionable in this release, said on
      ;; its checks as for no login (a deliberate pin change)
      (is (str/includes? err "    Dashboard        member   direct /dashboard    :allowed  [subject unprovisionable]  [proves first]"))
      (is (str/includes? err "    Dashboard        member   direct /dashboard    :allowed  [subject unprovisionable]  [proves last, again]"))
      (is (str/includes? err "    Admin            bot      direct /admin        :denied/redirect  [subject unprovisionable]"))
      ;; sl-5ns1 (S19 as asked): a control names the page it is looked for on —
      ;; member's first proving page, guest's first allowed page.
      (is (str/includes? err "    Nav.admin-link   member   presence on Dashboard :present"))
      (is (str/includes? err "    Nav.admin-link   admin    presence on Admin    :present"))
      (is (str/includes? err "    Nav.admin-link   guest    presence on Login    :denied/absent"))
      (is (str/includes? err "    Nav.dashboard-link guest    presence on Login    :denied/absent"))
      (is (str/includes? err "expectations warning: Reports has a door at /reports but :allowed never mentions it — UNMEASURED"))
      (is (str/includes? err "(expectations.edn:19)")))))

;; -----------------------------------------------------------------------------
;; EDN
;; -----------------------------------------------------------------------------

(deftest edn-summary-carries-the-matrix
  ;; sl-beaw (S23): the dry run's :matrix is THE RECORD with :status
  ;; :planned — the same shape a live run fills in, spec-valid.
  (let [{:keys [result out]} (run-captured (opts-for fixture-root :edn true))
        [summary :as forms] (edn-forms out)]
    (is (= 0 (:exit-code result)))
    (is (= 1 (count forms)))
    (is (= :dry-run (:run/status summary)))
    (is (not (contains? summary :run/scenario-exit-code)) "nothing ran: no fold to tell apart")
    (let [m (:matrix summary)]
      (is (record/valid? m) (record/explain m))
      (is (= :planned (:status m)))
      (is (nil? (:group m)) "the classic path: no setup group")
      (is (nil? (:result m)) "the run half is absent on a dry run")
      (is (= {:cells 17 :allowed-checks 7 :denial-checks 5 :element-checks 5 :control-shown-checks 2 :exception-cells 2
              :unmeasured 1 :not-checked 0 :underivable-no-instance 1 :unprovisionable 2
              :address-only-pages 0}
             (:summary m)))
      (is (= ["Forbidden" "Nav"] (get-in m [:bounds :regions-no-door])))
      (is (= ["Reports"] (get-in m [:bounds :unmeasured])))
      (is (= [] (get-in m [:bounds :address-only])))
      (is (= [] (get-in m [:bounds :no-proving-page])))
      (is (= [] (:errors m)))
      (is (not (contains? (:bounds m) :selection)) "no suite was read")
      (is (= "383c6e844ab1" (get-in m [:bounds :circumstance :id])))
      (is (= planner/scope-sentence (get-in m [:bounds :scope])) "the scope line rides the record")
      (is (= {:deadline-ms 3000 :interval-ms 100 :settle-ms 500}
             (select-keys (get-in m [:timing :web]) [:deadline-ms :interval-ms :settle-ms]))
          "the timing the run would use, on the dry run too")
      (is (= [{:subject :guest :interface :web :auth :none :status :planned}
              ;; sl-pr19: a gap known before the run, marked as the run will
              {:subject :member :interface :web :auth :costume :wears :member :status :unprovisionable
               :unprovisionable {:kind :costume}}
              {:subject :admin :interface :web :auth {:macro "admin logs in"} :status :planned}
              {:subject :bot :interface nil :status :unprovisionable :unprovisionable {:kind :no-session}}]
             (:sessions m))
          "every declared session planned unless it is a known gap; a type with no session anywhere is a row of its own")
      (is (= [["Admin" :guest :denial nil] ["Dashboard" :guest :denial nil] ["Login" :guest :allowed nil] ["Nav.admin-link" :guest :refusal nil] ["Nav.dashboard-link" :guest :refusal nil]
              ["Dashboard" :member :allowed :first] ["Admin" :member :denial nil] ["Nav.admin-link" :member :shown nil] ["Login" :member :allowed nil] ["Dashboard" :member :allowed :last]
              ["Admin" :admin :allowed :first] ["Nav.admin-link" :admin :shown nil] ["Login" :admin :allowed nil] ["Dashboard" :admin :allowed :last]
              ["Admin" :bot :denial nil] ["Dashboard" :bot :denial nil] ["Login" :bot :allowed nil] ["Nav.admin-link" :bot :refusal nil]]
             (mapv #(vector (or (:control %) (:page %)) (:subject %) (:check %) (:proves %))
                   (:checks m)))
          "session order (S6): every pair, the member's bracket closed by the revisit, the admin's by its second proving page")
      (is (true? (:revisit (nth (:checks m) 9))))
      (is (not-any? :verdict (:checks m)) "no verdicts on a dry run")
      (is (= "/admin" (:door (first (:checks m)))))
      (is (= "Login" (:on-page (nth (:checks m) 3))) "a control check names the page it is looked for on")
      (is (= ["Admin" "Dashboard" "Login"] (mapv :page (:pages m))))
      (is (= [:landmark :landmark :landmark] (mapv :recognition (:pages m))))
      (is (= [:member :admin] (:allowed (second (:pages m)))))
      (is (= [{:control "Nav.admin-link" :any? false :allowed [:member :admin]
               :denied [{:subject :guest :expected :denied/absent :interface :web}
                        {:subject :bot :expected :denied/absent :interface :web}]}]
             (:controls m))
          "the control lines apart from the page lines")
      (is (= [:expectations/page-unmeasured] (mapv :type (:warnings m)))))))

(deftest skip-denials-on-a-dry-run-builds-no-plan
  (testing "console: one line in the plan's place"
    (let [{:keys [result err]} (run-captured (opts-for fixture-root :skip-denials true))]
      (is (= 0 (:exit-code result)))
      (is (str/includes? err "derived denials: matrix skipped by filter (--skip-denials)"))
      (is (not (str/includes? err plan-view/header)))))
  (testing "--edn: the skipped record"
    (let [{:keys [out]} (run-captured (opts-for fixture-root :skip-denials true :edn true))
          m (:matrix (first (edn-forms out)))]
      (is (record/valid? m) (record/explain m))
      (is (= {:status :skipped :group nil :reason :filter :text "matrix skipped by filter (--skip-denials)"} m))))
  (testing "a broken file is still a planning error under the flag"
    (let [root (project-copy!
                (fn [sl] (spit (str sl "/expectations.edn") "{:expectations/version 1 :default {:expect :denied/redirect} :denial-classes {} :cells [{:region \"Nope\" :subject :guest :expect :denied/redirect}]}")))
          {:keys [result]} (run-captured (opts-for root :skip-denials true))]
      (is (= 2 (:exit-code result))))))

;; -----------------------------------------------------------------------------
;; A project without the file is untouched
;; -----------------------------------------------------------------------------

(deftest no-file-no-matrix
  (let [root "test/fixtures/plan-project"
        base {:paths [(str root "/sl/features/plan.feature")]
              :config-path (str root "/sl/shiftlefter.edn")
              :step-paths [(str root "/sl/steps/")]
              :dry-run true :no-color true :seed 42}
        console (run-captured base)
        edn-run (run-captured (assoc base :edn true))]
    (is (not (str/includes? (:err console) plan-view/header)))
    (is (not (contains? (first (edn-forms (:out edn-run))) :matrix)))))

;; -----------------------------------------------------------------------------
;; A broken file is exit 2, file + line, dry run and live run alike
;; -----------------------------------------------------------------------------

(deftest broken-file-is-a-planning-error-with-file-and-line
  (let [root (project-copy!
              (fn [sl]
                (spit (str sl "/expectations.edn")
                      "{:expectations/version 1\n :default {:expect :denied/redirect}\n :denial-classes {:denied/redirect {:desc \"d\" :signatures {:web {:region-visible \"Login\"}}}}\n :cells [{:region \"Nope\" :subject :guest :expect :denied/redirect}]}")))]
    (testing "dry run"
      (let [{:keys [result err]} (run-captured (opts-for root))]
        (is (= 2 (:exit-code result)))
        (is (str/includes? err "expectations error: cell row names unknown region \"Nope\""))
        (is (re-find #"expectations\.edn:4\)" err))
        (is (not (str/includes? err "bound successfully")) "before the plan, like every structural planning error")))
    (testing "live run: the same exit 2 before anything starts"
      (let [{:keys [result err]} (run-captured (opts-for root :dry-run false))]
        (is (= 2 (:exit-code result)))
        (is (re-find #"expectations\.edn:4\)" err))))
    (testing "--edn: the :planning block names the lint"
      (let [{:keys [result out]} (run-captured (opts-for root :edn true))
            summary (first (edn-forms out))]
        (is (= 2 (:exit-code result)))
        (is (= 2 (:run/exit-code summary)))
        (is (= :expectations/unknown-region (get-in summary [:planning :errors 0 :type])))
        ;; sl-6ux1: the site the console suffix prints, as data
        (let [site (get-in summary [:planning :errors 0 :def-site])]
          (is (= 4 (:line site)) (pr-str site))
          (is (str/ends-with? (str (:file site)) "expectations.edn") (pr-str site)))))))

(deftest malformed-circumstance-is-a-planning-error
  (let [root (project-copy!
              (fn [sl]
                (spit (str sl "/shiftlefter.edn")
                      (str/replace (slurp (str sl "/shiftlefter.edn"))
                                   ":circumstance {:feature-flags \"baseline\" :cohort :control}"
                                   ":circumstance {:feature-flags nil}"))))
        {:keys [result err]} (run-captured (opts-for root))]
    (is (= 2 (:exit-code result)))
    (is (str/includes? err "expectations error: :circumstance key :feature-flags has value nil"))))

;; -----------------------------------------------------------------------------
;; setup.clj: the whole declared plan, one matrix per invocation (P1)
;; -----------------------------------------------------------------------------

(def ^:private two-groups
  "(ns setup)
(defn setups [_config]
  [{:label \"members\" :start (fn [_] {}) :features [\"features/member.feature\" \"features/guest.feature\"]}
   {:label \"admins\" :start (fn [_] {}) :features [\"features/admin.feature\" \"features/held.feature\"]}])")

(deftest setup-narrowed-to-one-group-prints-the-same-matrix
  (let [root (project-copy! (fn [sl] (spit (str sl "/setup.clj") two-groups)))
        admin-only (str root "/sl/features/admin.feature")
        full (run-captured (opts-for root))]
    (testing "console: one block after the group's own line, identical to the full plan's"
      (let [{:keys [result err]} (run-captured (opts-for root :paths [admin-only]))
            block (fn [s] (subs s (str/index-of s plan-view/header)))]
        (is (= 0 (:exit-code result)))
        (is (= 1 (count (re-seq (re-pattern (java.util.regex.Pattern/quote plan-view/header)) err))))
        (is (< (line-index err "[admins] 1 scenario(s) bound successfully")
               (line-index err plan-view/header)))
        (is (= (block (:err full)) (block err)) "P1 by construction: the command line cannot change the matrix")
        (is (str/includes? err "  summary: allowed checks 7 · denial checks 5 · control checks 5 (2 shown, 3 refused) · exception rows 2 · unmeasured 1 · no-instance 1 · unprovisionable 2 · address-only pages 0"))))
    (testing "--edn narrowed: the aggregate form carries :matrix once; the group row does not"
      (let [{:keys [out]} (run-captured (opts-for root :paths [admin-only] :edn true))
            forms (edn-forms out)
            with-matrix (filter :matrix forms)]
        (is (= 1 (count with-matrix)))
        (is (contains? (first with-matrix) :invocation/status))
        (is (= 17 (get-in (first with-matrix) [:matrix :summary :cells])))
        (is (= "admins" (get-in (first with-matrix) [:matrix :group])) "the group the matrix WOULD run inside: the last selected")
        (is (record/valid? (:matrix (first with-matrix))) (record/explain (:matrix (first with-matrix))))))
    (testing "--edn full plan: still exactly one :matrix, on the aggregate"
      (let [{:keys [out]} (run-captured (opts-for root :paths [] :edn true))
            forms (edn-forms out)]
        (is (= 1 (count (filter :matrix forms))))
        (is (= :dry-run (:invocation/status (first (filter :matrix forms)))))))))

(deftest setup-single-group-matrix-rides-the-group-summary
  (let [root (project-copy!
              (fn [sl] (spit (str sl "/setup.clj")
                             "(ns setup)\n(defn setups [_config] [{:label \"all\" :start (fn [_] {}) :features [\"features/\"]}])")))
        {:keys [out]} (run-captured (opts-for root :paths [] :edn true))
        forms (edn-forms out)]
    (is (= 1 (count forms)) "a single declared group: no aggregate form")
    (is (= 17 (get-in (first forms) [:matrix :summary :cells])))
    (is (= 7 (get-in (first forms) [:matrix :summary :allowed-checks])))
    (is (= "all" (get-in (first forms) [:matrix :group])))
    (is (record/valid? (:matrix (first forms))) (record/explain (:matrix (first forms))))))
