(ns shiftlefter.runner.denials-live-e2e-test
  "sl-5ns1, live on both backends against the bundled fixture server: a
   temp project (Login with an h1 landmark, Dashboard behind the fixture's
   session with its welcome landmark, a visitor and a user who logs in
   through the form by a macro) run by `sl run` for real — every check
   matches; a wrong declaration turns the run red as an escalation; a
   wrong password fails the run as unprovisioned, by step. Pin P6 (sl-5ns1):
   the first look after `open-to!` already sees the committed address (a
   server-side redirect lands before the call returns).

   sl-beaw: every case asserts on THE RECORD (`:matrix` on the result), not
   on sentences; the first case also reads the `--edn` stream and holds the
   group form to the record's spec; every record is spec-checked (pin P6).

   Gated like every live test: SHIFTLEFTER_LIVE_WEBDRIVER (+ ChromeDriver)
   for Etaoin, SHIFTLEFTER_LIVE_PLAYWRIGHT=1 for Playwright."
  (:require [babashka.fs :as fs]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.demo.fixture.dashboard]
            [shiftlefter.demo.fixture.handler :as fh]
            [shiftlefter.demo.fixture.login]
            [shiftlefter.demo.fixture.server :as srv]
            [shiftlefter.denials.record :as record]
            [shiftlefter.examples.e2e-helpers :as h]
            [shiftlefter.runner.core :as rc]))

(defn- spit-file [dir rel content]
  (let [target (fs/path dir rel)]
    (fs/create-dirs (fs/parent target))
    (spit (str target) (if (string? content) content (pr-str content)))))

(def ^:private login-macro
  "name = user logs in
description = alice signs in through the fixture's form and waits for the dashboard
steps =
  When :user opens the browser to Login
  And :user fills Login.username with 'alice'
  And :user fills Login.password with '%s'
  And :user clicks Login.submit
  And :user waits for Dashboard.welcome
")

(defn- project!
  "A temp project against the fixture server at `base-url`."
  [{:keys [adapter base-url password allowed]
    :or {password "secret" allowed {"Login" :any "Dashboard" #{:user}}}}]
  (let [dir (str (fs/create-temp-dir {:prefix "sl-denials-live"}))
        sl (str (fs/path dir "sl"))]
    (spit-file sl "shiftlefter.edn"
               {:interfaces {:web {:type :web :adapter adapter
                                   :config {:base-url base-url :headless true}}}
                :runner {:macros {:enabled? true :registry-paths ["macros/login.ini"]}}
                ;; a short deadline so a wrong password fails fast at `waits for`
                :timing {:deadline-ms 2500 :interval-ms 100 :settle-ms 300}
                :enforcement {:unknown-subject :error :unknown-verb :warn
                              :unknown-object :error :unknown-interface :error}})
    (spit-file sl "glossary/subjects.edn"
               {:subjects {:visitor {:desc "anonymous" :session {:web {:auth :none}}}
                           :user {:desc "logged in" :session {:web {:auth {:macro "user logs in"}}}}}})
    (spit-file sl "glossary/intents/login.edn"
               {:intent "Login" :location {:web {:path "/login"}} :landmark :heading
                :elements {:heading {:bindings {:web {:xpath "//h1[normalize-space(.)='Login']"}}}
                           :username {:bindings {:web {:css "#username"}}}
                           :password {:bindings {:web {:css "#password"}}}
                           :submit {:bindings {:web {:css "button[type='submit']"}}}}})
    (spit-file sl "glossary/intents/dashboard.edn"
               {:intent "Dashboard" :location {:web {:path "/dashboard"}} :landmark :welcome
                :elements {:welcome {:bindings {:web {:css "#welcome"}}}
                           :logout {:bindings {:web {:css "a[href='/logout']"}}}}})
    (spit-file sl "macros/login.ini" (format login-macro password))
    (spit-file sl "expectations.edn"
               {:expectations/version 1
                :default {:expect :denied/redirect :element :denied/absent}
                :denial-classes {:denied/redirect {:desc "sent to Login"
                                                   :signatures {:web {:url-not :region :region-visible "Login"}}}
                                 :denied/absent {:desc "not rendered"
                                                 :signatures {:web {:element-absent true}}}}
                ;; sl-ilq3: the logout link is a CONTROL line — shown to the
                ;; user, refused (by the element default) to the visitor
                :allowed (assoc allowed "Dashboard.logout" #{:user})
                :cells []})
    (spit-file sl "features/visit.feature"
               "Feature: Visit\n  Scenario: The visitor sees the login page\n    Given :visitor opens the browser to Login\n    Then :visitor should be on Login\n")
    sl))

(defn- with-server [f]
  (let [{:keys [server port]} (srv/start-server (fh/build-handler {:pages [:login :dashboard]
                                                                   :users {"alice" "secret"}}))]
    (try (f (str "http://localhost:" port))
         (finally (srv/stop-server server)))))

(defn- run-captured
  "Run, capture both streams, and (pin P6) hold the record to the spec."
  [sl & {:as more}]
  (let [out (java.io.StringWriter.) err (java.io.StringWriter.)
        result (binding [*out* out *err* err]
                 (rc/execute! (merge {:paths [(str sl "/features/")] :config-path (str sl "/shiftlefter.edn")
                                      :no-color true :results-dir? false}
                                     more)))]
    (when-let [m (:matrix result)]
      (is (record/valid? m) (record/explain m)))
    {:result result :matrix (:matrix result) :out (str out) :err (str err)}))

(defn- edn-forms [s]
  (let [rdr (java.io.PushbackReader. (java.io.StringReader. s))]
    (loop [acc []] (let [f (edn/read {:eof ::eof} rdr)] (if (= ::eof f) acc (recur (conj acc f)))))))

(defn- check-of
  "The record's check for a page or control and a subject (the revisit excluded)."
  [m name subject]
  (first (filter #(and (= name (or (:control %) (:page %))) (= subject (:subject %)) (not (:revisit %)))
                 (:checks m))))

(defn- session-of [m subject]
  (some #(when (= subject (:subject %)) %) (:sessions m)))

(defn- verdicts-of [m subject]
  (mapv :verdict (filter #(= subject (:subject %)) (:checks m))))

(defn- live-matrix [adapter]
  (with-server
    (fn [base-url]
      (testing (str adapter ": every check matches — the record says so")
        (let [{:keys [result matrix err]} (run-captured (project! {:adapter adapter :base-url base-url}))]
          (is (= 0 (:exit-code result)) err)
          (is (= 0 (:scenario-exit-code result)))
          (is (= :ran (:status matrix)))
          (is (nil? (:group matrix)) "the classic path")
          (is (= 0 (get-in matrix [:result :exit-code])))
          (is (= [:provisioned :provisioned] (mapv :status (:sessions matrix))))
          (is (= :anonymous (get-in (session-of matrix :visitor) [:login :kind])))
          (is (= :macro (get-in (session-of matrix :user) [:login :kind])))
          (is (= [:match :match :not-reached] (verdicts-of matrix :visitor))
              "visitor: Login, Dashboard, the control (refused at Dashboard)")
          (is (= [:match :match :match :match] (verdicts-of matrix :user))
              "user: Dashboard [proves first], the logout link shown, Login, Dashboard [proves last, again]")
          (is (= :denied/redirect (get-in (check-of matrix "Dashboard" :visitor) [:seen :answer])))
          (is (= [:let-in :landmark] ((juxt :answer :grade) (:seen (check-of matrix "Dashboard" :user)))))
          (let [logout (check-of matrix "Dashboard.logout" :user)]
            (is (= [:shown :present "Dashboard" :present :match]
                   [(:check logout) (:expected logout) (get-in logout [:seen :on-page]) (get-in logout [:seen :answer]) (:verdict logout)])
                "the SHOWN check: looked for on its own page, seen")
            (is (number? (get-in logout [:seen :visible-after-ms]))))
          (is (= [:refusal :not-reached :refused "Dashboard"]
                 (let [c (check-of matrix "Dashboard.logout" :visitor)]
                   [(:check c) (:verdict c) (get-in c [:seen :reason]) (get-in c [:seen :on-page])])))
          (testing "the result counts (the headline's numbers, as data)"
            (is (= {:of 1 :demonstrated 1 :vacuous 0 :unobserved 0 :not-run 0} (get-in matrix [:result :page-denials])))
            (is (= {:of 1 :demonstrated 0 :not-corroborated 0 :present 0 :not-reached 1 :vacuous 0 :unobserved 0 :not-run 0}
                   (get-in matrix [:result :control-denials])))
            (is (= {:of 3 :let-in 3 :not-run 0} (get-in matrix [:result :allowed])))
            (is (= {:of 1 :shown 1 :not-run 0} (get-in matrix [:result :controls-shown]))))
          (testing "pin P6 (sl-5ns1): open-to! returns after the navigation committed — the FIRST look at the visitor's Dashboard already reads /login"
            (is (str/ends-with? (str (get-in (check-of matrix "Dashboard" :visitor) [:seen :first-url])) "/login")))))
      (testing (str adapter ": --edn — the group form carries the record, spec-valid, exit 0")
        (let [{:keys [result out err]} (run-captured (project! {:adapter adapter :base-url base-url}) :edn true)
              forms (edn-forms out)
              summary (first (filter :run/exit-code forms))]
          (is (= 0 (:exit-code result)))
          (is (= 1 (count forms)))
          (is (= 0 (:run/exit-code summary)))
          (is (= 0 (:run/scenario-exit-code summary)))
          (is (= :ran (get-in summary [:matrix :status])))
          (is (record/valid? (:matrix summary)) (record/explain (:matrix summary)))
          (is (str/includes? err "derived denials (run):") "the block still prints on stderr under --edn")))
      (testing (str adapter ": a wrong declaration — the visitor denied on Login — reads as an escalation and exits 1, in the stream too")
        (let [{:keys [result matrix out]} (run-captured (project! {:adapter adapter :base-url base-url
                                                                   :allowed {"Login" #{:user} "Dashboard" #{:user}}})
                                                        :edn true)
              summary (first (filter :run/exit-code (edn-forms out)))]
          (is (= 1 (:exit-code result)))
          (is (= :escalation (:verdict (check-of matrix "Login" :visitor))))
          (is (= :let-in (get-in (check-of matrix "Login" :visitor) [:seen :answer])))
          (is (= 1 (get-in matrix [:result :failures :escalation])))
          (is (= 1 (get-in matrix [:result :exit-code])))
          (testing "the fold that was missing: the group form is red while the scenarios passed"
            (is (= 1 (:run/exit-code summary)))
            (is (= 0 (:run/scenario-exit-code summary)))
            (is (= :failed (:run/status summary))))))
      (testing (str adapter ": a wrong password fails the run as unprovisioned, by step")
        (let [{:keys [result matrix]} (run-captured (project! {:adapter adapter :base-url base-url :password "wrong"}))
              user (session-of matrix :user)]
          (is (= 1 (:exit-code result)))
          (is (= :unprovisioned (:status user)))
          (is (= "user logs in" (get-in user [:unprovisioned :recipe])))
          (is (= ":user waits for Dashboard.welcome" (get-in user [:unprovisioned :step])))
          (is (= 1 (get-in matrix [:result :unprovisioned])))
          (is (= 1 (get-in matrix [:result :exit-code])))
          (is (not-any? #(= :user (:subject %)) (:checks matrix)) "its checks never run"))))))

(deftest ^:e2e live-matrix-etaoin
  (if h/live?
    (live-matrix :etaoin)
    (is true "skipped: SHIFTLEFTER_LIVE_WEBDRIVER unset")))

(deftest ^:e2e live-matrix-playwright
  (if h/live-playwright?
    (live-matrix :playwright)
    (is true "skipped: SHIFTLEFTER_LIVE_PLAYWRIGHT unset")))
