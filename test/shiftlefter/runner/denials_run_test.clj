(ns shiftlefter.runner.denials-run-test
  "sl-5ns1 through the runner, over the fake application: a LIVE `sl run`
   on a project with an expectations file executes the matrix after the
   scenarios — inside the last setup group before its :stop (call C6, pin
   P3), on the classic path after the one suite — prints the block on
   stderr with the ordinary summary (pin P7), folds the matrix exit code
   into the run's, and keeps the login pickle out of every scenario count
   and report (pin P2) while every matrix browser is a fresh one (pin P1).
   A group whose :start fails runs no matrix and says so (pin P3b).

   sl-beaw (S23/S24): the matrix runs BEFORE the scope's :run-end, so THE
   RECORD rides the EDN group form (`:matrix`, with the scenarios' own
   `:run/scenario-exit-code` beside the folded `:run/exit-code`), the HTML
   island and the JUnit file (the `derived denials` suite); `--skip-denials`
   skips it and every surface says so; a session the executor's throw ended
   is `:aborted`, exit 4, with every report still written (pin P1). Every
   record a run here produces is checked against the spec (pin P6)."
  (:require [babashka.fs :as fs]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.denials.executor :as executor]
            [shiftlefter.denials.planner :as planner]
            [shiftlefter.denials.plan-view :as plan-view]
            [shiftlefter.denials.record :as record]
            [shiftlefter.runner.core :as rc]
            [shiftlefter.stepengine.exec.abort :as abort]
            [shiftlefter.test-helpers.fake-app :as app]
            [shiftlefter.test-helpers.fake-clock :as fake-clock]))

(def ^:private fixture-root "test/fixtures/denials-project/sl")

;; The setup.clj written into the temp project reaches these through the
;; test ns (the core_setup_test pattern): the registry the fake app hands
;; it, and one ordered log for :stop beside the fake's cleanups.
(defonce log (atom []))
(defonce ^:private current (atom nil))
;; sl-dej4: the scripted clock the matrix AND the fake app run on in every
;; test here — made with the harness, handed to the run as :matrix-clock.
(defonce ^:private clock (atom nil))

(defn- clocked-harness
  "A fake-app harness whose adapter is :etaoin (the config's), on a fresh
   scripted clock (`behavior` gets `:now`)."
  [behavior]
  (let [c (fake-clock/clock)]
    (reset! clock c)
    (app/harness (assoc behavior :now (:now c)) {:adapter :etaoin})))

(defn ^:export start-fn [_config]
  (swap! log conj :start)
  {:adapter-registry (:registry @current)
   :stop (fn [] (swap! log conj :stop))})

(defn ^:export throwing-start-fn [_config]
  (throw (ex-info "the backend did not come up" {})))

(defn- harness!
  "A fresh fake-app harness whose adapter is :etaoin (the config's), with
   cleanups logged beside :stop."
  ([] (harness! {}))
  ([behavior]
   (let [h (clocked-harness behavior)]
     (add-watch (:closed h) ::log (fn [_ _ old new] (when (> (count new) (count old)) (swap! log conj :cleanup))))
     (reset! current h)
     h)))

(defn- spit-file [dir rel content]
  (let [target (fs/path dir rel)]
    (fs/create-dirs (fs/parent target))
    (spit (str target) content)))

(defn- project!
  "A temp copy of the fixture project's glossary, macros and expectations,
   with a one-scenario feature, a trivial step and the given setup.clj."
  [{:keys [setup]}]
  (let [dir (str (fs/create-temp-dir {:prefix "sl-denials-run"}))
        sl (str (fs/path dir "sl"))]
    (fs/create-dirs sl)
    (fs/copy-tree (str fixture-root "/glossary") (str (fs/path sl "glossary")))
    (fs/copy-tree (str fixture-root "/macros") (str (fs/path sl "macros")))
    (fs/copy (str fixture-root "/expectations.edn") (str (fs/path sl "expectations.edn")))
    (spit-file sl "shiftlefter.edn"
               (pr-str {:runner {:macros {:enabled? true :registry-paths ["macros/admin.ini"]}
                                 :step-paths ["steps"]}
                        :interfaces {:web {:type :web :adapter :etaoin :config {:base-url "http://fake"}}}
                        :costumes {:member {:interface :web}}
                        :timing {:deadline-ms 600 :interval-ms 10 :settle-ms 40}
                        :enforcement {:unknown-subject :error :unknown-verb :warn
                                      :unknown-object :error :unknown-interface :error}}))
    (spit-file sl "features/probe.feature" "Feature: Probe\n  Scenario: Trivial\n    Given a trivial assertion\n")
    (spit-file sl "steps/probe.clj"
               "(ns probe-steps (:require [shiftlefter.stepengine.registry :refer [defstep]]))\n(defstep #\"a trivial assertion\" [] nil)")
    (when setup (spit-file sl "setup.clj" setup))
    sl))

(def ^:private setup-one-group
  "(ns setup (:require [shiftlefter.runner.denials-run-test :as t]))
   (def setups [{:label \"app\" :start t/start-fn :features [\"features/probe.feature\"]}])")

(def ^:private setup-start-throws
  "(ns setup (:require [shiftlefter.runner.denials-run-test :as t]))
   (def setups [{:label \"app\" :start t/throwing-start-fn :features [\"features/probe.feature\"]}])")

(defn- records-of
  "Every record an in-process result carries: the classic path's, each
   group's."
  [result]
  (remove nil? (cons (:matrix result) (map :matrix (:groups result)))))

(defn- run-captured
  "Run, capture both streams, and (pin P6) hold every record the run
   produced to the spec."
  [opts]
  (let [out (java.io.StringWriter.) err (java.io.StringWriter.)
        result (binding [*out* out *err* err]
                 (rc/execute! (merge {:no-color true :results-dir? false :matrix-clock @clock} opts)))]
    (doseq [m (records-of result)]
      (is (record/valid? m) (record/explain m)))
    {:result result :out (str out) :err (str err)}))

(defn- edn-forms [s]
  (let [rdr (java.io.PushbackReader. (java.io.StringReader. s))]
    (loop [acc []] (let [f (edn/read {:eof ::eof} rdr)] (if (= ::eof f) acc (recur (conj acc f)))))))

(defn- line-index [text needle]
  (first (keep-indexed (fn [i l] (when (str/includes? l needle) i)) (str/split-lines text))))

(defn- report-paths []
  (let [dir (str (fs/create-temp-dir {:prefix "sl-denials-reports"}))]
    {:junit-xml (str (fs/path dir "junit.xml")) :html (str (fs/path dir "report.html"))}))

(defn- island-of [doc]
  (let [marker "id=\"run-data\">"
        start (long (+ (str/index-of doc marker) (count marker)))
        end (long (str/index-of doc "</script>" start))]
    (edn/read-string (subs doc start end))))

;; -----------------------------------------------------------------------------

(deftest the-matrix-runs-inside-the-last-group-before-its-stop
  (reset! log [])
  (let [h (harness!)
        sl (project! {:setup setup-one-group})
        {:keys [result err]} (run-captured {:paths [(str sl "/features/")] :config-path (str sl "/shiftlefter.edn")})]
    (testing "exit 0: the scenario passed and every check matched"
      (is (= 0 (:exit-code result)) err))
    (testing "order: start, the scenario, the matrix's browsers closed, then :stop (C6/P3)"
      (is (= [:start :cleanup :cleanup :stop] @log) (pr-str @log)))
    (testing "the block is on stderr with the ordinary summary, after it, naming the group (P7, P3a); the running notice before the summary (sl-beaw)"
      (let [notice (line-index err "derived denials: running the matrix (17 checks, 3 sessions)…")
            summary (line-index err "1 scenario(s): 1 passed")
            header (line-index err "derived denials (run, inside setup group \"app\"):")
            bounds (line-index err "  bounds:")
            ;; sl-tf6n (C9): the denominators are the plan's; the member's and
            ;; the bot's checks never ran and the headline says so
            ratio (line-index err "  summary: page denials demonstrated: 2 of 5; 0 vacuous; 3 not run · control denials demonstrated: 1 of 3; 1 absent, not corroborated (no user was shown Nav.dashboard-link); 1 not run · allowed: 4 of 7 let in; 3 not run; controls shown: 1 of 2; 1 not run")]
        (is (every? some? [notice summary header bounds ratio]) err)
        (is (< notice summary header bounds ratio))))
    (testing "the login pickle is not a scenario (P2): one scenario, one pass, no synthetic name anywhere"
      (is (= {:passed 1 :failed 0 :pending 0 :skipped 0} (select-keys (get-in result [:groups 0 :counts]) [:passed :failed :pending :skipped])))
      (is (not (str/includes? err "derived denials: admin logs in"))))
    (testing "fresh browsers (P1): two provisioned sessions, two factory calls, none shared with the scenario"
      (is (= 2 @(:created h)))
      (is (= 2 (count @(:closed h)))))
    (testing "THE RECORD rides the group result (sl-beaw)"
      (let [m (get-in result [:groups 0 :matrix])]
        (is (= :ran (:status m)))
        (is (= "app" (:group m)))
        (is (= 0 (get-in m [:result :exit-code])))
        (is (= 0 (get-in result [:groups 0 :scenario-exit-code])))
        (is (= 9 (count (:checks m))) "the two provisioned sessions' checks, the revisit included")
        (is (= [:provisioned :unprovisionable :provisioned :unprovisionable] (mapv :status (:sessions m))))))))

(deftest a-failing-matrix-turns-a-green-suite-red-and-the-record-says-which-half
  (reset! log [])
  (let [_ (harness! {:escalate? true})
        sl (project! {:setup setup-one-group})
        {:keys [result out err]} (run-captured {:paths [(str sl "/features/")] :config-path (str sl "/shiftlefter.edn") :edn true})
        forms (edn-forms out)
        summary (first (filter :run/exit-code forms))]
    (is (= 1 (:exit-code result)) "the scenario passed; the visitor's Admin visit was an escalation")
    (is (= :failed (:status result)))
    (is (str/includes? err "→ ESCALATION") "the block still goes to stderr under --edn (S23)")
    (is (str/includes? err "derived denials: running the matrix") "the running notice too")
    (is (= 1 (get-in result [:groups 0 :counts :passed])) "the scenarios' own count is untouched")
    (testing "the group form folds the matrix in and keeps the scenarios' code beside it (pin P3)"
      (is (= 1 (:run/exit-code summary)))
      (is (= :failed (:run/status summary)))
      (is (= 0 (:run/scenario-exit-code summary)))
      (is (= 1 (get-in summary [:matrix :result :exit-code])))
      (is (= :ran (get-in summary [:matrix :status])))
      (is (record/valid? (:matrix summary)) (record/explain (:matrix summary)))
      (is (= :escalation (:verdict (first (filter #(and (= "Admin" (:page %)) (= :guest (:subject %))) (get-in summary [:matrix :checks])))))))))

(deftest a-group-whose-start-failed-runs-no-matrix-and-says-so
  (reset! log [])
  (let [h (harness!)
        sl (project! {:setup setup-start-throws})
        {:keys [result err]} (run-captured {:paths [(str sl "/features/")] :config-path (str sl "/shiftlefter.edn")})]
    (is (= 2 (:exit-code result)))
    (is (str/includes? err "derived denials (run, inside setup group \"app\"):"))
    (is (str/includes? err "  NOT RUN: setup group \"app\" never reached its scenarios (its :start or planning failed) — nothing demonstrated, nothing counted"))
    (is (= 0 @(:created h)) "no browser opened")
    (is (not (str/includes? err "page denials demonstrated")))
    (testing "--edn: the :not-run record as a supplementary form after the group's planning form"
      (let [{:keys [out]} (run-captured {:paths [(str sl "/features/")] :config-path (str sl "/shiftlefter.edn") :edn true})
            forms (edn-forms out)
            supplementary (first (filter :matrix forms))]
        (is (= 2 (:run/exit-code (first forms))))
        (is (= {:status :not-run :group "app" :reason :group-planning-failed
                :text "setup group \"app\" never reached its scenarios (its :start or planning failed) — nothing demonstrated, nothing counted"}
               (:matrix supplementary)))
        (is (record/valid? (:matrix supplementary)) (record/explain (:matrix supplementary)))
        (is (not (contains? supplementary :run/exit-code)) "a supplementary form, not a summary")))))

(deftest the-classic-path-runs-the-matrix-after-the-suite
  (let [h (clocked-harness {})
        sl (project! {})
        {:keys [result err]} (run-captured {:paths [(str sl "/features/")] :config-path (str sl "/shiftlefter.edn")
                                            :adapter-registry (:registry h)})]
    (is (= 0 (:exit-code result)) err)
    (let [summary (line-index err "1 scenario(s): 1 passed")
          header (line-index err "derived denials (run):")]
      (is (every? some? [summary header]) err)
      (is (< summary header)))
    (is (= 2 @(:created h)))
    (is (= :ran (get-in result [:matrix :status])))
    (is (nil? (get-in result [:matrix :group])))
    (is (= 0 (get-in result [:matrix :result :exit-code])))))

(deftest under-edn-the-stream-carries-the-record-and-the-block-goes-to-stderr
  (let [h (clocked-harness {})
        sl (project! {})
        {:keys [result out err]} (run-captured {:paths [(str sl "/features/")] :config-path (str sl "/shiftlefter.edn")
                                                :adapter-registry (:registry h) :edn true})
        forms (edn-forms out)
        summary (first forms)]
    (is (= 0 (:exit-code result)))
    (is (= 1 (count forms)) "one summary form, the record on it")
    (is (not-any? #(str/includes? (pr-str %) "derived denials: admin logs in") forms) "the login pickle is in no form (P2)")
    (is (str/includes? err "derived denials (run):") "the block is on stderr, not in the stream (C8)")
    (is (= :ran (get-in summary [:matrix :status])))
    (is (= 0 (:run/scenario-exit-code summary)))
    (is (= {:of 5 :demonstrated 2 :vacuous 0 :unobserved 0 :not-run 3} (get-in summary [:matrix :result :page-denials])))
    (is (record/valid? (:matrix summary)) (record/explain (:matrix summary)))))

(deftest the-html-island-and-the-junit-file-carry-the-matrix
  (let [h (clocked-harness {})
        sl (project! {})
        {:keys [junit-xml html]} (report-paths)
        {:keys [result]} (run-captured {:paths [(str sl "/features/")] :config-path (str sl "/shiftlefter.edn")
                                        :adapter-registry (:registry h) :junit-xml junit-xml :html html})]
    (is (= 0 (:exit-code result)))
    (testing "JUnit: the derived denials suite, one case per session and per check, green"
      (let [xml (slurp junit-xml)]
        (is (str/includes? xml "<testsuite name=\"derived denials\""))
        (is (str/includes? xml "<property name=\"denials.bounds.unmeasured\" value=\"Reports\"/>"))
        (is (str/includes? xml "name=\"login · guest\" classname=\"derived denials\""))
        (is (str/includes? xml "name=\"Admin · guest\" classname=\"derived denials\""))
        (is (str/includes? xml "name=\"Dashboard · admin\" classname=\"derived denials\"") "the admin's closing proof is its own page, no revisit")
        (is (str/includes? xml "<skipped message=\"absent, not corroborated: no user was shown Nav.dashboard-link"))
        (is (not (re-find #"<(failure|error)\b" xml)) "exit 0: nothing red")))
    (testing "HTML: the island's summary carries the record"
      (let [island (island-of (slurp html))
            m (get-in island [:summary :matrix])]
        (is (= :ran (:status m)))
        (is (record/valid? m) (record/explain m))
        (is (= 0 (get-in island [:summary :scenario-exit-code])))))))

(deftest skip-denials-runs-the-scenarios-alone
  (let [h (clocked-harness {})
        sl (project! {})
        {:keys [junit-xml html]} (report-paths)
        {:keys [result out err]} (run-captured {:paths [(str sl "/features/")] :config-path (str sl "/shiftlefter.edn")
                                                :adapter-registry (:registry h) :skip-denials true :edn true
                                                :junit-xml junit-xml :html html})
        summary (first (edn-forms out))]
    (is (= 0 (:exit-code result)))
    (is (= 0 @(:created h)) "no browser opened for the matrix")
    (is (str/includes? err "derived denials: matrix skipped by filter (--skip-denials)"))
    (is (not (str/includes? err "running the matrix")))
    (is (= {:status :skipped :group nil :reason :filter :text "matrix skipped by filter (--skip-denials)"} (:matrix summary)))
    (is (not (contains? summary :run/scenario-exit-code)) "no fold happened")
    (testing "JUnit (pin P2): the suite with its properties and ONE skipped case carrying the reason"
      (let [xml (slurp junit-xml)]
        (is (str/includes? xml "<testsuite name=\"derived denials\" tests=\"1\" failures=\"0\" errors=\"0\" skipped=\"1\""))
        (is (str/includes? xml "<property name=\"denials.status\" value=\"skipped\"/>"))
        (is (str/includes? xml "<property name=\"denials.reason\" value=\"filter\"/>"))
        (is (str/includes? xml "<skipped message=\"matrix skipped by filter (--skip-denials)\"/>"))))
    (testing "HTML: the skipped record on the island"
      (is (= :skipped (get-in (island-of (slurp html)) [:summary :matrix :status]))))))

(deftest a-session-the-app-kills-is-aborted-exit-4-and-every-report-is-still-written
  ;; pin P1: a throw the fake app raises on a navigation (not observation
  ;; class) ends THAT session; the matrix goes on; :run-end fires; the
  ;; three files are written with the record saying where it died.
  (let [h (clocked-harness {:on-open (fn [path] (when (= "/dashboard" path) (throw (ex-info "the fake app fell over" {}))))})
        sl (project! {})
        {:keys [junit-xml html]} (report-paths)
        {:keys [result out err]} (run-captured {:paths [(str sl "/features/")] :config-path (str sl "/shiftlefter.edn")
                                                :adapter-registry (:registry h) :edn true
                                                :junit-xml junit-xml :html html})
        summary (first (edn-forms out))
        m (:matrix summary)
        session-of (fn [t] (first (filter #(= t (:subject %)) (:sessions m))))]
    (is (= 4 (:exit-code result)) "R10: degraded — the measurement was never made")
    (is (= :degraded (:status result)))
    (is (= 4 (:run/exit-code summary)))
    (is (= 0 (:run/scenario-exit-code summary)) "the scenario passed")
    (is (= :ran (:status m)) "the matrix ran; two of its sessions died")
    (is (= :aborted (:status (session-of :guest))))
    (is (= {:page "Dashboard" :subject :guest} (get-in (session-of :guest) [:aborted :at])))
    (is (= "the fake app fell over" (get-in (session-of :guest) [:aborted :error])))
    (is (str/starts-with? (:class (record/first-shiftlefter-frame (get-in (session-of :guest) [:aborted :frames]))) "shiftlefter.")
        "R1: the stream carries where it died")
    (is (str/includes? err " — in shiftlefter.") "…and the console prints the first ShiftLefter frame")
    (is (= :aborted (:status (session-of :admin))) "the admin's Dashboard visit died too")
    (is (= 2 (get-in m [:result :aborted])))
    (is (= 4 (get-in m [:result :exit-code])))
    (is (= [:match] (mapv :verdict (filter #(= :guest (:subject %)) (:checks m)))) "the guest's Admin check, judged before the throw")
    (is (every? :vacuous (filter #(and (= :guest (:subject %)) (= :denial (:check %))) (:checks m)))
        "its matches do not count: the session's proof never closed")
    (is (str/includes? err "ABORTED (degrades the run, exit 4): clojure.lang.ExceptionInfo: the fake app fell over — at Dashboard · guest"))
    (is (str/includes? err "  not measured: unobserved 0 · logins unobserved 0 · aborted 2 · unprovisionable 2\n"))
    (is (str/includes? err "  settle: 40 ms"))
    (is (= 2 (count @(:closed h))) "both browsers closed")
    (testing "the files are written, red beside exit 4"
      (let [xml (slurp junit-xml)]
        (is (str/includes? xml "<error type=\"aborted\" message=\"ABORTED (degrades the run, exit 4): clojure.lang.ExceptionInfo: the fake app fell over — at Dashboard · guest — in shiftlefter.")
            "the JUnit message carries the first ShiftLefter frame (R1)")
        (is (str/includes? xml "<skipped message=\"vacuous: session aborted before its proof closed")))
      (is (= :aborted (:status (first (filter #(= :guest (:subject %)) (get-in (island-of (slurp html)) [:summary :matrix :sessions])))))))))

(defn- dead-run
  "A run over a fake with `behavior`, --edn plus the two files; returns the
   summary form, the record, the JUnit text, the island and the streams."
  [behavior]
  (let [h (clocked-harness behavior)
        sl (project! {})
        {:keys [junit-xml html]} (report-paths)
        {:keys [result out err]} (run-captured {:paths [(str sl "/features/")] :config-path (str sl "/shiftlefter.edn")
                                                :adapter-registry (:registry h) :edn true
                                                :junit-xml junit-xml :html html})
        summary (first (edn-forms out))]
    {:result result :summary summary :matrix (:matrix summary) :err err
     :xml (slurp junit-xml) :island (island-of (slurp html)) :harness h}))

(deftest a-dead-transport-and-a-dead-app-both-read-unobserved-on-every-surface
  ;; sl-c809 (R11, pin P1): kill the app and run the matrix — nothing
  ;; counted as a denial, nothing a finding, the checks unobserved and
  ;; counted apart, exit 4, the three files written and red the right way.
  (doseq [[label behavior] [["the driver dead" {:dead? true}]
                            ["the app dead, the driver answering net::ERR_CONNECTION_REFUSED" {:refuse-navigation? true}]]]
    (testing label
      (let [{:keys [result summary matrix err xml island]} (dead-run behavior)
            admin (first (filter #(= :admin (:subject %)) (:sessions matrix)))]
        (is (= 4 (:exit-code result)))
        (is (= :degraded (:status result)))
        (is (= 4 (:run/exit-code summary)))
        (is (= 0 (:run/scenario-exit-code summary)) "the scenario passed (the fake answers the step)")
        (is (every? #(= :unobserved (:verdict %)) (:checks matrix)))
        (is (= {:of 5 :demonstrated 0 :vacuous 0 :unobserved 2 :not-run 3} (get-in matrix [:result :page-denials])))
        (is (= 0 (get-in matrix [:result :failures :escalation])))
        (is (= 4 (get-in matrix [:result :exit-code])))
        (is (str/includes? err "page denials demonstrated: 0 of 5; 0 vacuous; 2 unobserved; 3 not run · control denials demonstrated: 0 of 3; 2 unobserved; 1 not run · allowed: 0 of 7 let in; 6 not run; controls shown: 0 of 2; 2 not run")
            "C9: the same denominators as a live run; what never ran is named (the evidence ratios too, sl-p2ou)")
        (is (str/includes? xml "<error type=\"unobserved\" message=\"UNOBSERVED:"))
        (is (not (re-find #"<failure\b" xml)) "nothing is a finding")
        (is (= :unobserved (:verdict (first (get-in island [:summary :matrix :checks])))))
        (testing "the login the app never answered (pin P2)"
          (is (= :unprovisioned (:status admin)))
          (is (= :observation (get-in admin [:unprovisioned :class])))
          (is (str/includes? err "UNOBSERVED (the app never answered the login; degrades the run, exit 4): \"admin logs in\" failed at \":admin opens the browser to Login\""))
          (is (not (str/includes? err "fails the run")))
          (is (str/includes? xml "<error type=\"unobserved\" message=\"UNOBSERVED (the app never answered the login"))
          (is (str/includes? err "· logins failed 0\n") "the label fix: a login the app never answered did not FAIL…")
          (is (str/includes? err "not measured: unobserved 5 · logins unobserved 1 · aborted 0 · unprovisionable 2\n") "…it was not measured"))))))

(deftest a-wrong-password-is-still-a-failed-login
  ;; pin P2's other half: a recipe the app answered and refused stays
  ;; UNPROVISIONED, <failure>, exit 1
  (let [{:keys [result summary matrix err xml]} (dead-run {:never-log-in? true})
        admin (first (filter #(= :admin (:subject %)) (:sessions matrix)))]
    (is (= 1 (:exit-code result)) err)
    (is (= 1 (:run/exit-code summary)))
    (is (= :provisioned (:status admin)) "the recipe's steps passed; the proving pages catch it")
    (is (= 0 (get-in matrix [:result :logins-unobserved])))
    (is (str/includes? xml "<failure type=\"broken-entitlement\""))
    (is (not (str/includes? xml "type=\"unobserved\"")))))

(deftest the-scope-line-is-on-every-surface-verbatim
  ;; sl-c809 (S25): one definition, four surfaces, the same words
  (let [{:keys [matrix err xml island]} (dead-run {})
        line planner/scope-sentence]
    (is (= line (get-in matrix [:bounds :scope])) "the EDN record")
    (is (str/includes? err (str "\n    " line "\n")) "the console, its own bounds line")
    (let [lines (vec (str/split-lines err))
          sessions-at (first (keep-indexed (fn [i l] (when (str/starts-with? l "  sessions (type") i)) lines))]
      (is (= (str "    " line) (nth lines (dec sessions-at))) "…the LAST bounds line"))
    (is (str/includes? xml (str "<property name=\"denials.bounds.scope\" value=\"" line "\"/>")) "the JUnit properties")
    (is (= line (get-in island [:summary :matrix :bounds :scope])) "the HTML island")))

(defn- edit-expectations!
  "Rewrite the temp project's expectations file through `f` (the fixture
   file's comments go; the map order is the planner's then)."
  [sl f]
  (let [path (str (fs/path sl "expectations.edn"))]
    (spit path (pr-str (f (edn/read-string (slurp path)))))))

(deftest a-page-declared-not-checked-is-in-the-bounds-on-every-surface
  ;; S20 (sl-tf6n): the fixture's Reports, UNMEASURED today, declared not
  ;; checked with the reason in source — console, record, JUnit property, island
  (let [h (clocked-harness {})
        sl (project! {})
        _ (edit-expectations! sl #(assoc % :not-checked {"Reports" "needs a cart; no cold door"}))
        {:keys [junit-xml html]} (report-paths)
        {:keys [result out err]} (run-captured {:paths [(str sl "/features/")] :config-path (str sl "/shiftlefter.edn")
                                                :adapter-registry (:registry h) :edn true
                                                :junit-xml junit-xml :html html})
        m (:matrix (first (edn-forms out)))]
    (is (= 0 (:exit-code result)) err)
    (is (str/includes? err "    pages with a door that :allowed never mentions (UNMEASURED): none\n    pages declared not checked (reason in source): Reports (needs a cart; no cold door)\n"))
    (is (not (str/includes? err "UNMEASURED; add a line")) "no warning for a page the author declared")
    (is (= [{:page "Reports" :reason "needs a cart; no cold door"}] (get-in m [:bounds :not-checked])))
    (is (= 1 (get-in m [:summary :not-checked])))
    (is (str/includes? (slurp junit-xml) "<property name=\"denials.bounds.not-checked\" value=\"Reports (needs a cart; no cold door)\"/>"))
    (is (str/includes? (slurp junit-xml) "<property name=\"denials.bounds.unmeasured\" value=\"none\"/>"))
    (is (= [{:page "Reports" :reason "needs a cart; no cold door"}]
           (get-in (island-of (slurp html)) [:summary :matrix :bounds :not-checked])))))

(deftest a-page-nobody-is-allowed-on-carries-the-s22-label-on-every-surface
  ;; S22 (sl-tf6n): Reports #{} — the fake sends every browser to Login
  ;; there; both denials match and say only the refusal was seen
  (let [h (clocked-harness {})
        sl (project! {})
        _ (edit-expectations! sl #(assoc-in % [:allowed "Reports"] #{}))
        {:keys [junit-xml html]} (report-paths)
        {:keys [result out err]} (run-captured {:paths [(str sl "/features/")] :config-path (str sl "/shiftlefter.edn")
                                                :adapter-registry (:registry h) :edn true
                                                :junit-xml junit-xml :html html})
        m (:matrix (first (edn-forms out)))
        reports (filter #(= "Reports" (:page %)) (:checks m))
        label "only the refusal was seen: no user type is let in here"]
    (is (= 0 (:exit-code result)) err)
    (is (= [:guest :admin] (mapv :subject reports)) "the two types that ran (member and bot are unprovisionable)")
    (is (every? :nobody-let-in reports))
    (is (every? #(= :match (:verdict %)) reports))
    (is (not-any? :nobody-let-in (remove #(= "Reports" (:page %)) (:checks m))))
    (is (str/includes? err (str "Reports          guest    :denied/redirect  refused :denied/redirect at 0.0 s, settled 0.0 s → match (" label ")")))
    (testing "JUnit: the two cases are green passes — a passing case carries no message, so the label rides only a case that has one (vacuous, failing)"
      (is (str/includes? (slurp junit-xml) "name=\"Reports · guest\" classname=\"derived denials\""))
      (is (str/includes? (slurp junit-xml) "name=\"Reports · admin\" classname=\"derived denials\"")))
    (is (every? :nobody-let-in (filter #(= "Reports" (:page %)) (get-in (island-of (slurp html)) [:summary :matrix :checks]))))
    (is (str/includes? err "pages with no allowed type declared (every type denied): Reports"))))

(deftest a-dry-run-opens-no-browser
  (let [h (clocked-harness {})
        sl (project! {})
        {:keys [result err]} (run-captured {:paths [(str sl "/features/")] :config-path (str sl "/shiftlefter.edn")
                                            :adapter-registry (:registry h) :dry-run true})]
    (is (= 0 (:exit-code result)))
    (is (str/includes? err "derived denials (plan — nothing runs):"))
    (is (not (str/includes? err "derived denials (run")))
    (is (= 0 @(:created h)))))

(defn- dashboard-without-landmark! [sl]
  (spit-file sl "glossary/intents/dashboard.edn"
             (pr-str {:intent "Dashboard" :location {:web {:path "/dashboard"}}
                      :elements {:greeting {:bindings {:web {:css "[data-testid='greeting']"}}}}})))

(deftest a-type-this-release-can-run-with-no-proving-page-is-a-planning-error-before-any-browser-opens
  ;; S13 as amended (Chair 11-14): Dashboard's landmark removed, so the member
  ;; (allowed only on Dashboard and Login) has no page at landmark grade that
  ;; separates it from the guest — exit 2, dry run and live alike, the fix
  ;; named. The fixture's member logs in by costume, a gap this release
  ;; cannot run (sl-lmdi e, the next test); here it logs in by a recipe.
  (let [h (clocked-harness {})
        sl (project! {})
        subjects (str (fs/path sl "glossary/subjects.edn"))
        _ (spit subjects (-> (slurp subjects)
                             (str/replace "           :wears :member\n" "")
                             (str/replace ":instances [:alice]\n           :session {:web {:auth :costume}}"
                                          ":instances [:alice]\n           :session {:web {:auth {:macro \"admin logs in\"}}}")))
        _ (dashboard-without-landmark! sl)
        expected "expectations error: user type :member has a login but no proving page on web — Dashboard would prove it: add :landmark to the intent — a denial of a user never shown to be logged in proves nothing (glossary/subjects.edn:8)"]
    (is (str/includes? (slurp subjects) ":instances [:alice]\n           :session {:web {:auth {:macro \"admin logs in\"}}}")
        "the member's recipe is in place")
    (testing "live"
      (let [{:keys [result err]} (run-captured {:paths [(str sl "/features/")] :config-path (str sl "/shiftlefter.edn")
                                                :adapter-registry (:registry h)})]
        (is (= 2 (:exit-code result)))
        (is (str/includes? err expected) err)
        (is (not (str/includes? err "scenario(s):")) "nothing ran, scenarios included")
        (is (= 0 @(:created h)) "no browser opened")))
    (testing "dry run prints the same error"
      (let [{:keys [result err]} (run-captured {:paths [(str sl "/features/")] :config-path (str sl "/shiftlefter.edn")
                                                :adapter-registry (:registry h) :dry-run true})]
        (is (= 2 (:exit-code result)))
        (is (str/includes? err expected))
        (is (not (str/includes? err "derived denials (plan")))))))

(deftest a-gap-with-no-proving-page-runs-with-its-gap-line
  ;; sl-lmdi (e), the Chair's F9 razor: the fixture's member logs in by
  ;; costume, which this release cannot run — a gap known before the run.
  ;; With no proving page it is still that gap, warned by its gap line; the
  ;; run is not stopped and the exit code does not move.
  (let [h (clocked-harness {})
        sl (project! {})
        _ (dashboard-without-landmark! sl)
        gap-line "derived denials warning: 4 checks not run: :member logs in by costume (:auth :costume); the costume layer arrives in 0.5.9"]
    (testing "live: the scenarios and the matrix run"
      (let [{:keys [result err]} (run-captured {:paths [(str sl "/features/")] :config-path (str sl "/shiftlefter.edn")
                                                :adapter-registry (:registry h)})]
        (is (not= 2 (:exit-code result)) err)
        (is (str/includes? err gap-line) err)
        (is (not (str/includes? err "no proving page")) err)
        (is (str/includes? err "1 scenario(s): 1 passed") err)
        (is (str/includes? err "derived denials (run") err)))
    (testing "dry run: the plan, with the same gap line"
      (let [{:keys [result err]} (run-captured {:paths [(str sl "/features/")] :config-path (str sl "/shiftlefter.edn")
                                                :adapter-registry (:registry h) :dry-run true})]
        (is (= 0 (:exit-code result)) err)
        (is (str/includes? err gap-line))
        (is (str/includes? err "derived denials (plan — nothing runs):"))
        (is (str/includes? err "    subjects unprovisionable: member, bot"))))))

;; -----------------------------------------------------------------------------
;; sl-llzq: the matrix belongs to the last selected group BY POSITION — two
;; groups without a :label share the display label "<unlabeled>", never the
;; matrix
;; -----------------------------------------------------------------------------

(defn ^:export first-start-fn [_config]
  (swap! log conj :start-first)
  {:adapter-registry (:registry @current)
   :stop (fn [] (swap! log conj :stop-first))})

(def ^:private setup-two-unlabeled
  "(ns setup (:require [shiftlefter.runner.denials-run-test :as t]))
   (def setups [{:start t/first-start-fn :features [\"features/stub.feature\"]}
                {:start t/start-fn :features [\"features/probe.feature\"]}])")

(def ^:private setup-two-unlabeled-last-throws
  "(ns setup (:require [shiftlefter.runner.denials-run-test :as t]))
   (def setups [{:start t/first-start-fn :features [\"features/stub.feature\"]}
                {:start t/throwing-start-fn :features [\"features/probe.feature\"]}])")

(defn- two-group-project! [setup]
  (let [sl (project! {:setup setup})]
    (spit-file sl "features/stub.feature" "Feature: Stub\n  Scenario: Stub up\n    Given a trivial assertion\n")
    sl))

(deftest two-unlabeled-groups-run-the-matrix-once-in-the-last
  (reset! log [])
  (let [h (harness!)
        sl (two-group-project! setup-two-unlabeled)
        {:keys [result err]} (run-captured {:paths [(str sl "/features/")] :config-path (str sl "/shiftlefter.edn")})
        records (keep :matrix (:groups result))]
    (is (= 0 (:exit-code result)) err)
    (is (= 1 (count records)) "ONE matrix record, not one per unlabeled group")
    (is (nil? (get-in result [:groups 0 :matrix])) "the first group ran no matrix")
    (is (= :ran (get-in result [:groups 1 :matrix :status])) "the last group ran it")
    (is (= 2 @(:created h)) "one matrix's browsers: two sessions, opened once")
    (is (= [:start-first :stop-first :start :cleanup :cleanup :stop] @log)
        "the matrix's browsers close inside the LAST group, before its :stop")
    (is (= 1 (count (re-seq #"derived denials: running the matrix" err))))))

(deftest a-last-unlabeled-group-that-never-started-is-the-one-not-run-record
  (reset! log [])
  (let [h (harness!)
        sl (two-group-project! setup-two-unlabeled-last-throws)
        {:keys [result out]} (run-captured {:paths [(str sl "/features/")] :config-path (str sl "/shiftlefter.edn") :edn true})
        forms (edn-forms out)
        supplementary (filter #(and (:matrix %) (not (contains? % :run/exit-code))) forms)]
    (is (= 2 (:exit-code result)))
    (is (= 0 @(:created h)) "no matrix browser opened — group 1 is not the matrix's group")
    (is (empty? (keep :matrix (:groups result))) "no group result carries a matrix")
    (is (= 1 (count supplementary)) "exactly one :not-run record")
    (is (= :not-run (get-in (first supplementary) [:matrix :status])))
    (is (= :group-planning-failed (get-in (first supplementary) [:matrix :reason])))))

;; -----------------------------------------------------------------------------
;; sl-xyo0: a malformed expectations shape is exit 2 with a line, never exit 3
;; -----------------------------------------------------------------------------

(deftest a-malformed-expectations-shape-is-a-planning-error-through-the-dry-run
  (doseq [[label f re]
          [[":cells [42]" #(assoc % :cells [42]) #"cell row must be a map, got 42"]
           [":any-of 1" #(assoc-in % [:denial-classes :denied/redirect :signatures :web] {:any-of 1})
            #":any-of must be a non-empty vector"]
           ["mixed keys" #(assoc-in % [:denial-classes :denied/redirect :signatures :web] {"a" 1 :b 2})
            #"unknown signature key"]]]
    (testing label
      (let [h (clocked-harness {})
            sl (project! {})
            _ (edit-expectations! sl f)
            {:keys [result err]} (run-captured {:paths [(str sl "/features/")] :config-path (str sl "/shiftlefter.edn")
                                                :adapter-registry (:registry h) :dry-run true})]
        (is (= 2 (:exit-code result)) err)
        (is (re-find re err) err)
        (is (re-find #"expectations error: .*expectations\.edn:\d+\)" err) "file AND line")
        (is (= 0 @(:created h)))))))

;; -----------------------------------------------------------------------------
;; sl-zmch: the classic path — strike one during the suite, strike two
;; during the matrix reaches the crash row; the matrix opens nothing
;; -----------------------------------------------------------------------------

(deftest a-second-ctrl-c-during-the-matrix-reaches-the-crash-row
  (let [h (clocked-harness {})
        sl (project! {})
        strike-two (atom nil)
        orig executor/run-matrix!]
    (spit-file sl "features/probe.feature"
               "Feature: Probe\n  Scenario: Trivial\n    Given a trivial assertion\n    And the user presses Ctrl-C\n    And a trivial assertion\n")
    (spit-file sl "steps/ctrl_c.clj"
               "(ns ctrl-c-steps (:require [shiftlefter.stepengine.registry :refer [defstep]] [shiftlefter.stepengine.exec.abort :as abort]))\n(defstep #\"the user presses Ctrl-C\" [] (abort/cold-sigint!) nil)")
    (with-redefs [executor/run-matrix! (fn [o]
                                         ;; the second strike, while the matrix runs
                                         (reset! strike-two (abort/cold-sigint!))
                                         (orig o))]
      (let [{:keys [result err]} (run-captured {:paths [(str sl "/features/")] :config-path (str sl "/shiftlefter.edn")
                                                :adapter-registry (:registry h)})]
        (testing "strike two during the matrix is the crash row, not a no-op"
          (is (= :crash (:outcome @strike-two)) (pr-str @strike-two))
          (is (false? (:finalizing? @strike-two)) "the final writes had not begun"))
        (testing "the stopped run opened no matrix browser and blames no login"
          (is (= 0 @(:created h)))
          (is (not-any? #(= :unprovisioned (:status %)) (get-in result [:matrix :sessions])))
          (is (every? #(#{:aborted :unprovisionable} (:status %)) (get-in result [:matrix :sessions]))
              (pr-str (map :status (get-in result [:matrix :sessions])))))
        (is (= 4 (:exit-code result)) err)))))

;; -----------------------------------------------------------------------------
;; sl-d7ob (b), sl-pr19: the dry run warns, before any browser, in the gap words
;; -----------------------------------------------------------------------------

(deftest a-recipe-acting-as-a-wearing-persona-is-warned-before-any-browser
  (let [h (clocked-harness {})
        sl (project! {})
        subjects (str (fs/path sl "glossary/subjects.edn"))]
    (spit subjects (str/replace (slurp subjects)
                                ":admin  {:desc \"Administrator\""
                                ":admin  {:desc \"Administrator\" :instances [{:id :alicia :wears :alicia-jacket}]"))
    (spit (str (fs/path sl "macros/admin.ini"))
          "name = admin logs in\ndescription = d\nsteps =\n  Given :admin/alicia opens the browser to Login\n")
    (let [{:keys [result err]} (run-captured {:paths [(str sl "/features/")] :config-path (str sl "/shiftlefter.edn")
                                              :adapter-registry (:registry h) :dry-run true})]
      (is (= 0 (:exit-code result)) err)
      ;; sl-pr19 (Chair 11-21): one wording for every gap known before the
      ;; run — a deliberate pin change from the d7ob words
      (is (re-find #"derived denials warning: \d+ checks? not run: :admin's login recipe \"admin logs in\" acts as :admin/alicia, who wears :alicia-jacket; the costume layer arrives in 0\.5\.9"
                   err)
          err)
      (is (= 0 @(:created h))))))

;; -----------------------------------------------------------------------------
;; sl-s6lj (3), sl-4dih (b): a settle time with no room to arrive and hold
;; below the deadline is a planning error (the Chair 11-25: settle-ms <=
;; deadline-ms - 3 x interval-ms)
;; -----------------------------------------------------------------------------

(deftest a-settle-time-with-no-room-below-the-deadline-is-a-planning-error
  (doseq [[timing expect-exit bound]
          [[{:deadline-ms 4000 :interval-ms 100 :settle-ms 3999} 2 3700] ; the Chair's pin
           [{:deadline-ms 4000 :interval-ms 100 :settle-ms 3701} 2 3700]
           [{:deadline-ms 4000 :interval-ms 100 :settle-ms 3700} 0 nil]  ; the edge holds
           [{:deadline-ms 600 :interval-ms 10 :settle-ms 600} 2 570]     ; at the deadline, as before
           [{:deadline-ms 600 :interval-ms 10 :settle-ms 700} 2 570]
           [{:deadline-ms 600 :interval-ms 10 :settle-ms 40} 0 nil]]]
    (testing (pr-str timing)
      (let [h (clocked-harness {})
            sl (project! {})
            cfg (str (fs/path sl "shiftlefter.edn"))
            _ (spit cfg (str/replace (slurp cfg) "{:deadline-ms 600, :interval-ms 10, :settle-ms 40}" (pr-str timing)))
            {:keys [result err]} (run-captured {:paths [(str sl "/features/")] :config-path cfg
                                                :adapter-registry (:registry h) :dry-run true})]
        (is (str/includes? (slurp cfg) (pr-str timing)) "the timing was written")
        (is (= expect-exit (:exit-code result)) err)
        (if (= 2 expect-exit)
          (do (is (str/includes? err (str ":timing :settle-ms " (:settle-ms timing) " leaves no room on web: with :deadline-ms "
                                          (:deadline-ms timing) " and :interval-ms " (:interval-ms timing)
                                          " it must be at most " bound " (deadline - 3 x interval)"))
                  err)
              (is (str/includes? err "an answer that appears at the second look could never hold for settle-ms before the deadline") err))
          (is (not (str/includes? err "leaves no room"))))
        (is (= 0 @(:created h)))))))

;; -----------------------------------------------------------------------------
;; sl-p6g1: a glossary that does not load is a planning error, at once
;; -----------------------------------------------------------------------------

(deftest a-broken-subjects-glossary-is-its-own-planning-error-once
  (doseq [[label content] [["malformed EDN" "{:subjects {:guest {:desc \"v\"}"]
                           ["an invalid entry" (pr-str {:subjects {:guest {:desc "v" :instances "not-a-vector"
                                                                          :session {:web {:auth :none}}}}})]]
          dry? [true false]]
    (testing (str label (if dry? ", dry run" ", live run"))
      (let [h (clocked-harness {})
            sl (project! {})
            _ (spit (str (fs/path sl "glossary/subjects.edn")) content)
            {:keys [result err]} (run-captured (cond-> {:paths [(str sl "/features/")] :config-path (str sl "/shiftlefter.edn")
                                                        :adapter-registry (:registry h)}
                                                 dry? (assoc :dry-run true)))]
        (is (= 2 (:exit-code result)) err)
        (is (= 1 (count (re-seq #"Glossary error: " err))) (str "the glossary's own error, ONCE:\n" err))
        (is (str/includes? err "subjects.edn") "it names the file")
        (is (not (str/includes? err "known: []")) "never the empty-glossary lints")
        (is (not (str/includes? err "expectations error")) "nothing validated against an empty glossary")
        (is (= 0 @(:created h)) "no browser opened")))))

;; -----------------------------------------------------------------------------
;; sl-pr19 (Chair 11-21 11:05): a gap known before the run — a costume, a
;; costume layer, no login declared — is warned as soon as it is seen, on
;; every surface, and the exit code does not move
;; -----------------------------------------------------------------------------

(defn- gap-project!
  "The fixture project (member logs in by costume, bot declares nothing)
   plus a reviewer who wears a costume beside a recipe."
  []
  (let [sl (project! {})
        subjects (str (fs/path sl "glossary/subjects.edn"))]
    (spit subjects (str/replace (slurp subjects)
                                ":bot    {:desc"
                                (str ":reviewer {:desc \"Reviewer\" :wears :member"
                                     " :session {:web {:auth {:macro \"admin logs in\"}}}}\n  :bot    {:desc")))
    ;; a user type needs a proving page: the reviewer sees the Dashboard
    (let [ex (str (fs/path sl "expectations.edn"))]
      (spit ex (str/replace (slurp ex) "\"Dashboard\"      #{:admin :member}" "\"Dashboard\"      #{:admin :member :reviewer}")))
    sl))

(defn- exact-line-index [text line]
  (first (keep-indexed (fn [i l] (when (= l line) i)) (str/split-lines text))))

(defn- gap-kinds [gaps] (set (map (juxt :subject :kind) gaps)))

(def ^:private expected-gaps
  #{[:member :costume] [:reviewer :costume-layer] [:bot :no-session]})

(deftest a-gap-known-before-the-run-is-warned-at-planning-and-in-the-dry-summary
  (let [h (clocked-harness {})
        sl (gap-project!)
        dry {:paths [(str sl "/features/")] :config-path (str sl "/shiftlefter.edn")
             :adapter-registry (:registry h) :dry-run true}
        {:keys [result err]} (run-captured dry)
        ;; the record, from the --edn summary (the console block is not
        ;; printed under --edn)
        m (:matrix (first (edn-forms (:out (run-captured (assoc dry :edn true))))))
        gaps (:gaps m)]
    (is (= 0 (:exit-code result)) err)
    (is (= expected-gaps (gap-kinds gaps)) (pr-str gaps))
    (is (every? pos-int? (map :checks gaps)))
    (testing "the planning warning, one per gap, before the plan block"
      (doseq [g gaps]
        (let [w (str "derived denials warning: " (plan-view/gap-text g))]
          (is (str/includes? err w) err)
          (is (< (line-index err w) (line-index err "derived denials (plan")) err))))
    (testing "the Chair's words for a wearing type"
      (is (re-find #"derived denials warning: \d+ checks not run: :reviewer wears a costume \(:member\); the costume layer arrives in 0\.5\.9" err) err))
    (testing "the dry summary names each gap in checks"
      (let [summary-at (line-index err "  summary: allowed checks")]
        (doseq [g gaps]
          (is (< summary-at (exact-line-index err (str "  " (plan-view/gap-text g)))) err))))
    (testing "the dry record marks a known-gap session unprovisionable, as the run will"
      (let [by (into {} (map (juxt :subject identity)) (:sessions m))]
        (is (= {:kind :costume} (get-in by [:member :unprovisionable])) (pr-str (:member by)))
        (is (= {:kind :costume-layer} (get-in by [:reviewer :unprovisionable])) (pr-str (:reviewer by)))
        (is (= :planned (get-in by [:admin :status])))))
    (is (= 0 @(:created h)))))

(deftest a-gap-known-before-the-run-is-warned-on-a-live-run-and-the-exit-stays-0
  (let [h (clocked-harness {})
        sl (gap-project!)
        {:keys [junit-xml html]} (report-paths)
        {:keys [result err]} (run-captured {:paths [(str sl "/features/")] :config-path (str sl "/shiftlefter.edn")
                                            :adapter-registry (:registry h) :junit-xml junit-xml :html html})
        m (:matrix result)
        gaps (:gaps m)]
    (is (= 0 (:exit-code result)) "a gap known before the run never moves the exit code")
    (is (= expected-gaps (gap-kinds gaps)) (pr-str gaps))
    (testing "warned before the matrix runs, and again in the run's summary"
      (doseq [g gaps]
        (let [w (str "derived denials warning: " (plan-view/gap-text g))]
          (is (< (line-index err w) (line-index err "derived denials (run):")) err)
          (is (< (line-index err "  not measured:") (exact-line-index err (str "  " (plan-view/gap-text g)))
                 (line-index err "  settle:"))
              err))))
    (testing "JUnit: each gap's login case stays <skipped>"
      (let [xml (slurp junit-xml)]
        (doseq [t ["member" "reviewer" "bot"]]
          (is (re-find (re-pattern (str "name=\"login · " t "\"[^>]*>\\s*<skipped ")) xml) (str t "\n" xml)))
        (is (not (re-find #"<(failure|error)\b" xml)))))
    (testing "HTML: the island carries the gaps the report draws"
      (is (= gaps (get-in (island-of (slurp html)) [:summary :matrix :gaps]))))))

;; -----------------------------------------------------------------------------
;; sl-gv9l (a), Warden A29: the :not-run record reaches JUnit and HTML — it
;; was built only for stderr and the supplementary --edn form, and the JUnit
;; branch that renders it was dead
;; -----------------------------------------------------------------------------

(defn- assert-not-run-on-files! [junit-xml html reason]
  (let [xml (slurp junit-xml)
        m (get-in (island-of (slurp html)) [:summary :matrix])]
    (is (str/includes? xml "<testsuite name=\"derived denials\" tests=\"1\" failures=\"0\" errors=\"0\" skipped=\"1\""))
    (is (str/includes? xml "<property name=\"denials.status\" value=\"not-run\"/>"))
    (is (re-find #"<skipped message=\"derived denials not run: setup group &quot;app&quot; " xml) xml)
    (is (= :not-run (:status m)) (pr-str m))
    (is (= reason (:reason m)))
    (is (record/valid? m) (record/explain m))))

(deftest a-start-that-throws-puts-the-not-run-line-in-junit-and-html
  (reset! log [])
  (let [_h (harness!)
        sl (project! {:setup setup-start-throws})
        {:keys [junit-xml html]} (report-paths)
        {:keys [result err]} (run-captured {:paths [(str sl "/features/")] :config-path (str sl "/shiftlefter.edn")
                                            :junit-xml junit-xml :html html})]
    (is (= 2 (:exit-code result)) err)
    (assert-not-run-on-files! junit-xml html :group-planning-failed)
    (is (= :setup/start-threw (-> (island-of (slurp html)) :diagnostics :errors first :type))
        "J5: the page a :start throw never had, with the group's error on it")))

(deftest a-group-planning-error-keeps-its-page-and-adds-the-not-run-line
  (reset! log [])
  (let [h (harness!)
        sl (project! {:setup setup-one-group})
        _ (spit-file sl "features/probe.feature" "Feature: Probe\n  Scenario: Trivial\n    Given a step nobody defined\n")
        {:keys [junit-xml html]} (report-paths)
        {:keys [result err]} (run-captured {:paths [(str sl "/features/")] :config-path (str sl "/shiftlefter.edn")
                                            :junit-xml junit-xml :html html})]
    (is (= 2 (:exit-code result)) err)
    (is (= 0 @(:created h)))
    (assert-not-run-on-files! junit-xml html :group-planning-failed)
    (let [island (island-of (slurp html))]
      (is (= :planning-failed (get-in island [:summary :status])))
      (is (seq (get-in island [:diagnostics :undefined])) "the group's own diagnostics are kept"))))

(defn ^:export aborting-first-start-fn [_config]
  (abort/request!)
  {})

(def ^:private setup-abort-then-app
  "(ns setup (:require [shiftlefter.runner.denials-run-test :as t]))
   (def setups [{:label \"first\" :start t/aborting-first-start-fn :features [\"features/stub.feature\"]}
                {:label \"app\" :start t/start-fn :features [\"features/probe.feature\"]}])")

(deftest a-group-skipped-by-an-abort-puts-the-not-run-line-on-the-contents-page
  (reset! log [])
  (let [h (harness!)
        sl (two-group-project! setup-abort-then-app)
        {:keys [junit-xml html]} (report-paths)
        {:keys [result err]} (run-captured {:paths [(str sl "/features/")] :config-path (str sl "/shiftlefter.edn")
                                            :junit-xml junit-xml :html html})]
    (is (= 4 (:exit-code result)) err)
    (is (= 0 @(:created h)) "the matrix's group never started")
    (assert-not-run-on-files! junit-xml html :group-skipped)
    (is (some? (:toc (island-of (slurp html)))) "the invocation's contents page")
    (is (str/includes? (slurp junit-xml) "run aborted") "the abort's suite stays beside it")))
