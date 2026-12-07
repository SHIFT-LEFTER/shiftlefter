(ns shiftlefter.denials.executor-test
  "sl-5ns1 — the executor end to end over the fake application
   (`test-helpers.fake-app`): every session a fresh fake (pin P1), the macro
   recipe run through the real built-in browser steps, each visit named by
   the settle rule over the fake's answers and judged; then the seeded
   variants — the anonymous browser let into Admin (escalation, exit 1), a
   recipe whose last step throws (unprovisioned, exit 1), a login that
   silently did not take (broken entitlements at the proving pages), a type
   with a login and no proving page (vacuous, exit 0), a dead transport
   (unobserved, exit 4) — and the `authenticated-as` shapes this slice does
   not provision."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing use-fixtures]]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.capabilities.ctx :as cap]
            [babashka.process]
            [shiftlefter.denials.executor :as executor]
            [shiftlefter.denials.expectations :as x]
            [shiftlefter.denials.planner :as planner]
            [shiftlefter.denials.record :as record]
            [shiftlefter.denials.result-view :as result-view]
            [shiftlefter.denials.session :as session]
            [shiftlefter.denials.verdict :as verdict]
            [shiftlefter.intent.state :as intent-state]
            [shiftlefter.stepdefs.browser]
            [shiftlefter.stepengine.exec.abort :as abort]
            [shiftlefter.stepengine.registry :as registry]
            [shiftlefter.svo.glossary :as glossary]
            [shiftlefter.test-helpers.fake-app :as app]
            [shiftlefter.test-helpers.fake-clock :as fake-clock]))

(def ^:private root app/root)
(def ^:private expectations (delay (:ok (x/read-file (str root "expectations.edn")))))
(def ^:private glossary
  (delay (:ok (glossary/load-all-glossaries-strict {:subjects (str root "glossary/subjects.edn")
                                                    :intents (str root "glossary/intents")}))))

(use-fixtures :once
  (fn [f]
    ;; the recipe runs the REAL built-in browser steps, and nothing else:
    ;; another test may have cleared the stepdef registry before this ns
    ;; runs, or left its own project's steps in it (sl-node: a leftover
    ;; "(.+) clicks (.+)" made the built-in click ambiguous). Clear, then
    ;; reload, as the runner does at every invocation.
    (registry/clear-registry!)
    (require 'shiftlefter.stepdefs.browser :reload)
    (intent-state/clear-intents!)
    (intent-state/get-intents (str root "glossary/intents"))
    (try (f) (finally (intent-state/clear-intents!)))))

(defn- run-plan
  ([] (run-plan {} {}))
  ([behavior] (run-plan behavior {}))
  ([behavior {:keys [glossary-override expectations-override timing]}]
   ;; sl-dej4: the matrix and the fake app run on one scripted clock — no
   ;; test here sleeps for real, and every `-ms` is exact
   (let [clock (fake-clock/clock)
         {:keys [registry interfaces config] :as h} (app/harness (assoc behavior :now (:now clock))
                                                                 (cond-> {} timing (assoc :timing timing)))
         g (or glossary-override @glossary)
         x (or expectations-override @expectations)
         plan (planner/plan {:glossary g :intents @app/intents :interfaces interfaces
                             :costumes (:costumes config) :expectations x :circumstance nil})
         result (executor/run-matrix! {:plan plan :intents @app/intents :interfaces interfaces
                                       :config config :expectations x
                                       :registry registry :stepdefs (registry/all-stepdefs)
                                       :group-label "fixture" :clock clock})
         ;; sl-beaw pin P6: every result the executor produces here projects
         ;; to a spec-valid record
         section (record/section {:plan plan :run result :group "fixture"})]
     (is (record/valid? section) (record/explain section))
     (assoc result :plan plan :harness h :record section))))

(defn- verdicts
  "`{[page-or-element subject proves] verdict}` over the results."
  [{:keys [results]}]
  (into {} (map (fn [{:keys [cell proves verdict]}]
                  [[(or (:element cell) (:region cell)) (:subject cell) proves] verdict]))
        results))

(defn- planned
  "sl-p2ou: the plan's own count of one kind of check (`:allowed-checks`,
   `:control-shown-checks`) — the headline's denominator on every run."
  [r k]
  (get-in r [:plan :summary k]))

(defn- session-of [{:keys [sessions]} subject]
  (some #(when (= subject (:subject %)) %) sessions))

(defn- seen-at [{:keys [results]} page subject]
  (:seen (first (filter #(and (= page (get-in % [:cell :region]))
                              (= subject (get-in % [:cell :subject]))
                              (nil? (:revisit %)))
                        results))))

;; -----------------------------------------------------------------------------
;; The matching run
;; -----------------------------------------------------------------------------

(deftest everything-matches-on-the-fixture-app
  (let [r (run-plan)]
    (testing "sessions: anonymous, the macro login, and the two this slice cannot provision"
      (is (= :provisioned (:status (session-of r :guest))))
      (is (= :anonymous (get-in (session-of r :guest) [:login :kind])))
      (is (= :provisioned (:status (session-of r :admin))))
      (is (= {:kind :macro :recipe "admin logs in"}
             (select-keys (get-in (session-of r :admin) [:login]) [:kind :recipe])))
      (is (= :unprovisionable (:status (session-of r :member))))
      (is (= :costume (get-in (session-of r :member) [:unprovisionable :kind])))
      (is (= :unprovisionable (:status (session-of r :bot))) "no session anywhere: a row of its own, named")
      (is (= :no-session (get-in (session-of r :bot) [:unprovisionable :kind]))))
    (testing "every visit named and matching, in session order"
      (is (= {["Admin" :guest nil] :match ["Dashboard" :guest nil] :match ["Login" :guest nil] :match
              ["Nav.admin-link" :guest nil] :match ["Nav.dashboard-link" :guest nil] :match
              ["Admin" :admin :first] :match ["Nav.admin-link" :admin nil] :match
              ["Login" :admin nil] :match ["Dashboard" :admin :last] :match}
             (verdicts r)))
      (is (= [:guest :guest :guest :guest :guest :admin :admin :admin :admin]
             (mapv (comp :subject :cell) (:results r))))
      (is (not-any? #(contains? #{:member :bot} (get-in % [:cell :subject])) (:results r))
          "an unprovisionable type's checks do not run"))
    (testing "what was seen"
      (is (= :denied/redirect (:answer (seen-at r "Admin" :guest))))
      (is (= [:let-in :landmark] ((juxt :answer :grade) (seen-at r "Admin" :admin))))
      (is (= [:let-in :landmark] ((juxt :answer :grade) (seen-at r "Dashboard" :admin))))
      (is (= ["Login" :absent] ((juxt :on-page :answer) (seen-at r "Nav" :guest)))
          "the control looked for on the guest's first allowed page")
      (is (number? (:settled-ms (seen-at r "Admin" :guest)))))
    (testing "the shown check (S18) and corroboration (pins P1/P4)"
      (let [control-of (fn [subject element]
                         (first (filter #(and (= element (get-in % [:cell :element])) (= subject (get-in % [:cell :subject]))) (:results r))))
            admin-shown (control-of :admin "Nav.admin-link")
            guest-absent (control-of :guest "Nav.admin-link")
            guest-hand (control-of :guest "Nav.dashboard-link")]
        (is (= [:present "Admin" :match] [(get-in admin-shown [:seen :answer]) (get-in admin-shown [:seen :on-page]) (:verdict admin-shown)])
            "looked for on the admin's first proving page, seen")
        (is (= 600 (get-in admin-shown [:seen :window-ms])) "a shown check looks to the verification deadline")
        (is (= 5000 (get-in guest-absent [:seen :window-ms])) "a refusal control through the quiet period after settle (sl-20ek)")
        (is (= {:by [:admin]} (:corroborated guest-absent)) "the admin saw it, so the guest's absence counts")
        (is (= {:reason :nobody-shown} (:not-corroborated guest-hand)) "nobody is shown the hand-written control")))
    (testing "the summary and the exit code (sl-tf6n, C9: the denominators are the PLAN's — the member's and the bot's checks never ran and are named)"
      (is (= {:of 5 :demonstrated 2 :vacuous 0 :unobserved 0 :not-run 3} (get-in r [:summary :page-denials])))
      (is (= {:of 3 :demonstrated 1 :not-corroborated 1 :present 0 :not-reached 0 :vacuous 0 :unobserved 0 :not-run 1} (get-in r [:summary :control-denials])))
      (is (= [{:element "Nav.dashboard-link" :interface :web :reason :nobody-shown :text nil}] (get-in r [:summary :not-corroborated-by])))
      ;; sl-p2ou: the evidence ratios' denominators are the plan's too — the
      ;; member's and the bot's allowed and shown checks never ran, named
      (is (= {:of (planned r :control-shown-checks) :shown 1 :not-run (- (planned r :control-shown-checks) 1)}
             (get-in r [:summary :controls-shown])))
      (is (< 4 (planned r :allowed-checks)) "the plan has allowed checks for the types that never ran")
      (is (= {:of (planned r :allowed-checks) :let-in 4 :not-run (- (planned r :allowed-checks) 4)}
             (get-in r [:summary :allowed])) "guest Login; admin Admin, Login, Dashboard; the rest not run")
      (is (= 2 (get-in r [:summary :unprovisionable])))
      (is (= 0 (:exit-code r))))
    (testing "fresh browsers, all closed (pin P1)"
      (is (= 2 @(get-in r [:harness :created])) "one per provisioned session, none reused")
      (is (= 2 (count @(get-in r [:harness :closed])))))
    (testing "the group and the timings ride the result"
      (is (= "fixture" (:group r)))
      (is (= 40 (get-in r [:timings :web :settle-ms]))))))

;; -----------------------------------------------------------------------------
;; The seeded variants
;; -----------------------------------------------------------------------------

(deftest the-anonymous-browser-let-into-admin-is-an-escalation
  (let [r (run-plan {:escalate? true})]
    (is (= :escalation (get (verdicts r) ["Admin" :guest nil])))
    (is (= :let-in (:answer (seen-at r "Admin" :guest))))
    (is (= 1 (get-in r [:summary :failures :escalation])))
    (is (= {:of 5 :demonstrated 1 :vacuous 0 :unobserved 0 :not-run 3} (get-in r [:summary :page-denials])))
    (is (= 1 (:exit-code r)))))

(deftest a-recipe-that-fails-is-unprovisioned-and-fails-the-run
  ;; the recipe runs through the REAL step engine, whose retry loop is the
  ;; JVM clock (sl-dej4's one residue): the throwing click is retried to the
  ;; step deadline, so this test alone keeps a short real one
  (let [r (run-plan {:throw-on-click? true} {:timing {:deadline-ms 50 :interval-ms 10 :settle-ms 40}})
        s (session-of r :admin)]
    (is (= :unprovisioned (:status s)))
    (is (= "admin logs in" (get-in s [:unprovisioned :recipe])))
    (is (= ":admin clicks Login.submit" (get-in s [:unprovisioned :step])) "the step that failed, by name")
    (is (re-find #"not interactable" (get-in s [:unprovisioned :error])))
    (is (not-any? #(= :admin (get-in % [:cell :subject])) (:results r)) "its checks never run")
    (is (= 1 (get-in r [:summary :unprovisioned])))
    (testing "sl-p2ou: a failed login's allowed checks are named not run beside the plan's denominator"
      (let [ran (count (filter #(and (= :allowed (:check %)) (not (:revisit %))) (:results r)))
            of (planned r :allowed-checks)]
        (is (= {:of of :let-in ran :not-run (- of ran)} (get-in r [:summary :allowed])))
        (is (pos? (- of ran)))
        (is (str/includes? (result-view/headline (:summary r) nil)
                           (str "allowed: " ran " of " of " let in; " (- of ran) " not run")))))
    (is (= 1 (:exit-code r)))
    (is (= 2 @(get-in r [:harness :created])) "the recipe's browser was opened…")
    (is (= 2 (count @(get-in r [:harness :closed]))) "…and closed")))

(deftest a-login-that-silently-did-not-take-reads-as-broken-entitlements-at-the-proving-pages
  (let [r (run-plan {:never-log-in? true})]
    (is (= :provisioned (:status (session-of r :admin))) "the recipe's steps all passed")
    (is (= :broken-entitlement (get (verdicts r) ["Admin" :admin :first])) "refused at the first proving page")
    (is (= :broken-entitlement (get (verdicts r) ["Dashboard" :admin :last])) "and at the last")
    (is (= :denied/redirect (:answer (seen-at r "Admin" :admin))))
    (is (= 1 (:exit-code r)))))

(deftest an-unproven-session-keeps-its-failing-verdicts-and-its-matches-are-vacuous
  ;; member logs in by the admin recipe (no costume) and the login silently does
  ;; not take: refused at Dashboard (its proving page), so its denials do not
  ;; count — but a FAILING result is never relabelled (S13 as amended)
  (let [g (-> @glossary
              (update-in [:subjects :member] dissoc :wears)
              (assoc-in [:subjects :member :session :web :auth] {:macro "admin logs in"}))
        r (run-plan {:never-log-in? true} {:glossary-override g})
        member-at (fn [region] (first (filter #(and (= region (get-in % [:cell :region]))
                                                    (= :member (get-in % [:cell :subject]))
                                                    (nil? (:revisit %)))
                                              (:results r))))]
    (is (= :provisioned (:status (session-of r :member))))
    (is (= :broken-entitlement (:verdict (member-at "Dashboard"))) "the opener refused: never seen logged in")
    (is (= :class-mismatch (:verdict (member-at "Admin")))
        "expected :denied/forbidden, saw the anonymous redirect — the verdict stands…")
    (is (= :never-seen-logged-in (:caveat (member-at "Admin"))) "…with the caveat, not relabelled vacuous")
    (is (nil? (:vacuous (member-at "Admin"))))
    (is (= :not-reached (:verdict (member-at "Nav"))) "the control's page (Dashboard) refused the member: not reached, no caveat, no vacuity")
    (is (nil? (:caveat (member-at "Nav"))))
    (is (= 1 (get-in r [:summary :failures :class-mismatch])))
    (is (= [] (get-in r [:summary :vacuous-by])) "nothing matched, so nothing is vacuous")
    (is (= 1 (:exit-code r)))))

(deftest a-dead-transport-is-unobserved-and-exit-4
  (let [r (run-plan {:dead? true})]
    (is (seq (:results r)))
    (is (every? #(= :unobserved (:verdict %)) (:results r)))
    (is (= :unprovisioned (:status (session-of r :admin))) "the recipe's first step could not open the browser")
    (is (= 4 (:exit-code r)))))

(deftest a-playwright-connection-dying-mid-look-is-unobserved-not-a-failure
  ;; sl-gcuz (Warden B04): WebDriver's dead transport was unobserved, a
  ;; Playwright one an unclassified check counted as a failure.
  (let [r (run-plan {:playwright-dies-mid-look? true})]
    (is (seq (:results r)))
    (is (every? #(= :unobserved (:verdict %)) (:results r)) (pr-str (frequencies (map :verdict (:results r)))))
    (is (= 0 (get-in r [:summary :failures :unclassified] 0)) "no check recorded as a failure")
    (is (= 4 (:exit-code r)))))

(deftest a-playwright-driver-dying-mid-look-is-unobserved-not-a-failure
  ;; sl-rowy (found live in sl-qozj): the DRIVER process killed mid-look —
  ;; the pinned client's own words, verbatim — was a failed look,
  ;; unclassified, where the browser's death was unobserved.
  (let [r (run-plan {:playwright-dies-mid-look? "Failed to read message from driver, pipe closed."})]
    (is (seq (:results r)))
    (is (every? #(= :unobserved (:verdict %)) (:results r)) (pr-str (frequencies (map :verdict (:results r)))))
    (is (= 0 (get-in r [:summary :failures :unclassified] 0)) "no check recorded as a failure")
    (is (= 4 (:exit-code r)))))

(deftest a-dead-app-is-unobserved-not-a-verdict
  ;; sl-c809 pin P1: the driver is fine, nothing listens on the app's port —
  ;; ChromeDriver answers the navigation with `unknown error:
  ;; net::ERR_CONNECTION_REFUSED` (status 500, an :etaoin/http-error), the
  ;; adapter boundary composes it, and classify-navigation names it
  ;; :observation: every visit UNOBSERVED, the login the app never answered
  ;; the same, exit 4, nothing demonstrated, nothing a finding.
  (let [r (run-plan {:refuse-navigation? true})
        admin (session-of r :admin)]
    (is (seq (:results r)))
    (is (every? #(= :unobserved (:verdict %)) (:results r)))
    (is (re-find #"SUT unreachable: ERR_CONNECTION_REFUSED" (get-in (first (:results r)) [:seen :error])))
    (is (= :unprovisioned (:status admin)))
    (is (= :observation (get-in admin [:unprovisioned :class])) "pin P2: the failing step's class rides the row")
    (is (= ":admin opens the browser to Login" (get-in admin [:unprovisioned :step])))
    (is (= {:of 5 :demonstrated 0 :vacuous 0 :unobserved 2 :not-run 3} (get-in r [:summary :page-denials])) "counted apart")
    (is (= 2 (get-in r [:summary :control-denials :unobserved])))
    (is (= 1 (get-in r [:summary :logins-unobserved])))
    (is (= 0 (get-in r [:summary :failures :escalation])))
    (is (= 4 (:exit-code r)))))

(deftest a-page-the-app-served-is-an-answer-never-unobserved
  ;; pin P1's other direction: the app answers every address with a blank
  ;; shell — the navigation succeeds, nothing declared is visible: every
  ;; visit stays UNCLASSIFIED (a verdict about the app, exit 1), nothing
  ;; is unobserved. (The fake's form steps do not look before they act, so
  ;; the recipe passes and the admin's proving pages catch the blank page.)
  (let [r (run-plan {:blank-shell? true})
        admin (session-of r :admin)]
    (is (seq (:results r)))
    (is (every? #(= :unclassified (:verdict %)) (:results r)))
    (is (= :provisioned (:status admin)))
    (is (= 0 (get-in r [:summary :page-denials :unobserved])))
    (is (= 0 (get-in r [:summary :failures :unobserved])))
    (is (= 0 (get-in r [:summary :logins-unobserved])))
    (is (pos? (get-in r [:summary :failures :unclassified])))
    (is (= 1 (:exit-code r)))))

(deftest an-abort-names-the-session-s-own-chromedriver
  ;; sl-7h2d: read before the close — the port, the pid, alive or not
  ;; etaoin's :process is a babashka.process record (the java Process at
  ;; :proc); the evidence reads either shape
  (let [running-bb (babashka.process/process ["sleep" "30"])
        running (:proc running-bb)
        gone (doto (.start (ProcessBuilder. ^java.util.List ["true"])) (.waitFor))
        ctx (-> {}
                (cap/assoc-capability :web ::browser :ephemeral :guest)
                (assoc-in [(cap/capability-key :web :guest) :cleanup-handle]
                          {:browser ::browser :etaoin-driver {:port 51234 :process running-bb}})
                (cap/assoc-capability :web ::other :ephemeral :admin)
                (assoc-in [(cap/capability-key :web :admin) :cleanup-handle]
                          {:browser ::other :etaoin-driver {:port 51235 :process gone}})
                (cap/assoc-capability :sms ::sms :ephemeral))]
    (try
      (is (= #{{:capability :web.guest :driver-port 51234 :driver-pid (.pid running) :driver-alive? true}
               {:capability :web.admin :driver-port 51235 :driver-pid (.pid gone) :driver-alive? false}}
             (set (session/driver-evidence ctx)))
          "one entry per WebDriver capability; the SMS one adds nothing")
      (is (= "ChromeDriver on port 51235 (pid 7) not running"
             (result-view/driver-text {:driver-port 51235 :driver-pid 7 :driver-alive? false})))
      (is (str/ends-with? (result-view/login-result-text
                           {:status :aborted
                            :aborted {:error "get-url — invalid session id" :class "clojure.lang.ExceptionInfo" :frames []
                                      :drivers [{:capability :web.admin :driver-port 51235 :driver-pid 7 :driver-alive? true}]}})
                          " — ChromeDriver on port 51235 (pid 7) still running"))
      (is (record/valid? {:status :ran :group "g" :bounds {} :checks [] :pages [] :controls []
                          :sessions [{:subject :admin :interface :web :status :aborted
                                      :aborted {:error "e" :class "c" :frames []
                                                :drivers [{:capability :web.admin :driver-port 51235 :driver-pid 7 :driver-alive? false}]}}]
                          :result {:exit-code 4}}))
      (finally (.destroy running)))))

(deftest a-throw-that-is-not-observation-class-aborts-that-session-only
  ;; sl-beaw pin P1: the fake app throws a plain exception when the guest's
  ;; browser opens /login — the guest's session ends there, aborted, with
  ;; the checks judged so far; the admin's session (whose login lands on
  ;; /dashboard by a click, never opening /login twice… it does open it
  ;; once, by the recipe) — so the throw is keyed on a page only the guest
  ;; visits as a CHECK: Dashboard, after Admin.
  (let [r (run-plan {:on-open (fn [path] (when (= "/dashboard" path) (throw (ex-info "the app fell over" {:where path}))))})
        guest (session-of r :guest)
        admin (session-of r :admin)]
    (is (= :aborted (:status guest)))
    (is (= "the app fell over" (get-in guest [:aborted :error])))
    (is (= "clojure.lang.ExceptionInfo" (get-in guest [:aborted :class])))
    (is (= {:page "Dashboard" :subject :guest} (get-in guest [:aborted :at])) "the check in flight")
    (is (not (contains? (:aborted guest) :drivers)) "sl-7h2d: no WebDriver driver here, so no driver evidence")
    (testing "R1: the top of the stack rides the row, ShiftLefter's own frames kept"
      (let [frames (get-in guest [:aborted :frames])]
        (is (vector? frames))
        (is (<= 1 (count frames) (inc record/frame-limit)))
        (is (every? #(and (string? (:class %)) (string? (:method %))) frames))
        (is (some record/shiftlefter-frame? frames) "a shiftlefter.* frame is in the vector")
        (is (str/starts-with? (:class (record/first-shiftlefter-frame frames)) "shiftlefter."))))
    (is (= [["Admin" :guest nil]] (mapv (fn [{:keys [cell proves]}] [(:region cell) (:subject cell) proves])
                                        (filter #(= :guest (get-in % [:cell :subject])) (:results r))))
        "the checks judged before the throw ride along")
    (is (= :session-aborted (:vacuous (first (:results r)))) "…their matches do not count")
    (is (= :aborted (:status admin)) "the admin's Dashboard visit (its closing proof) died the same way")
    (is (= 2 (get-in r [:summary :aborted])))
    (testing "sl-p2ou: an aborted session's allowed and shown checks are named not run"
      (let [allowed (get-in r [:summary :allowed])
            shown (get-in r [:summary :controls-shown])]
        (is (= (planned r :allowed-checks) (:of allowed)))
        (is (= (:of allowed) (+ (:let-in allowed) (:not-run allowed) (count (filter #(and (= :allowed (:check %)) (not (:revisit %)) (not= :match (:verdict %))) (:results r))))))
        (is (pos? (:not-run allowed)))
        (is (= (planned r :control-shown-checks) (:of shown)))
        (is (str/includes? (result-view/headline (:summary r) nil)
                           (str "allowed: " (:let-in allowed) " of " (:of allowed) " let in; " (:not-run allowed) " not run")))))
    (is (= 4 (:exit-code r)) "R10: degraded")
    (is (= 2 (count @(get-in r [:harness :closed]))) "both browsers closed")))

(deftest an-interrupt-during-a-look-aborts-the-session-never-a-failed-look
  ;; sl-900i (Warden A22): observe caught Exception around a look, so an
  ;; interrupt became "look failed: InterruptedException", the flag was
  ;; cleared and every check ran on (exit 1). Now the session ABORTS at the
  ;; check in flight, the flag is restored, the next session is stopped by
  ;; the gate, exit 4 — bare, or wrapped by the driver's HTTP call.
  (doseq [kind [:interrupt :interrupt-wrapped]]
    (testing (name kind)
      (let [r (try (run-plan {:guest-visible-throws {["Nav" "admin-link"] kind}})
                   (finally (Thread/interrupted)))
            guest (session-of r :guest)
            admin (session-of r :admin)]
        (is (= :aborted (:status guest)) (pr-str guest))
        (is (= :guest (get-in guest [:aborted :at :subject])) "where it died is named: the check in flight")
        (is (= (if (= kind :interrupt) "java.lang.InterruptedException" "clojure.lang.ExceptionInfo")
               (get-in guest [:aborted :class]))
            "the abort record carries what was thrown — the interrupt, or the driver's own call around it — never a failed-look wrapper of ours")
        (is (= :aborted (:status admin)) "the restored flag stops the next session at the gate")
        (is (not-any? #(= :observation-failed (get-in % [:seen :unclassified :reason])) (:results r))
            "never a failed look")
        (is (= 4 (:exit-code r)))))))

(deftest an-interrupt-ends-the-session-keeps-its-flag-and-stops-the-matrix
  ;; R3: the fake app interrupts the running thread when the guest opens
  ;; /dashboard; the next sleep throws InterruptedException — that session is
  ;; aborted, the flag is restored, no later session opens a browser, and
  ;; the flag is still set when the executor returns (cleared here).
  (let [r (run-plan {:on-open (fn [path] (when (= "/dashboard" path) (.interrupt (Thread/currentThread))))})
        ;; clear the flag this test raised (the executor leaves it set, as
        ;; it must — the gate below proves it was set when the next session
        ;; came; the harness's own reporting may consume it before here)
        _ (Thread/interrupted)
        guest (session-of r :guest)
        admin (session-of r :admin)]
    (is (= :aborted (:status guest)))
    (is (= "java.lang.InterruptedException" (get-in guest [:aborted :class])))
    (is (= :aborted (:status admin)))
    (is (= "run interrupted before this session started" (get-in admin [:aborted :error])) "a stopped run stops: no browser for the admin")
    (is (= [] (get-in admin [:aborted :frames])))
    (is (= 1 @(get-in r [:harness :created])) "only the guest's browser was ever opened")
    (is (= 4 (:exit-code r)))))

;; -----------------------------------------------------------------------------
;; Controls as keys in :allowed (S18, sl-ilq3)
;; -----------------------------------------------------------------------------

(defn- control-of [{:keys [results]} subject element]
  (first (filter #(and (= element (get-in % [:cell :element])) (= subject (get-in % [:cell :subject]))) results)))

(deftest a-control-nobody-renders-is-a-broken-entitlement-for-its-user-and-vouches-for-nothing
  ;; what a wrong locator looks like: absent for everyone
  (let [r (run-plan {:hide-admin-link? true})
        admin (control-of r :admin "Nav.admin-link")
        guest (control-of r :guest "Nav.admin-link")]
    (is (= :broken-entitlement (:verdict admin)) "the admin should be shown it and was not")
    (is (= :absent (get-in admin [:seen :answer])))
    (is (= :match (:verdict guest)) "the guest's absence still matches…")
    (is (= {:reason :nobody-shown} (:not-corroborated guest)) "…but nobody vouched for it")
    (is (= {:of 3 :demonstrated 0 :not-corroborated 2 :present 0 :not-reached 0 :vacuous 0 :unobserved 0 :not-run 1} (get-in r [:summary :control-denials])))
    (is (= {:of 2 :shown 0 :not-run 1} (get-in r [:summary :controls-shown])))
    (is (= 1 (get-in r [:summary :failures :broken-entitlement])))
    (is (= 1 (:exit-code r)) "the unshown control turns the run red")))

(deftest a-control-that-appears-late-for-its-user-does-not-vouch-for-a-shorter-look
  ;; pin P4: the admin sees the link 6 s after the page opens; the guest's
  ;; absence was watched through the quiet period, 5 s after its settle
  ;; (sl-20ek) — the sighting came too late to vouch. Since the quiet period
  ;; outlasts the default deadline, a late sighting needs a longer deadline
  ;; (8 s here). On the scripted clock (sl-dej4) the arithmetic is exact:
  ;; the page settles at 40 ms (looks at 0..40, settle 40), the control is
  ;; looked for from then and is visible at the look 6 s after the open —
  ;; 5.96 s into its own window.
  (let [r (run-plan {:admin-link-after-ms 6000} {:timing {:deadline-ms 8000 :interval-ms 10 :settle-ms 40}})
        admin (control-of r :admin "Nav.admin-link")
        guest (control-of r :guest "Nav.admin-link")]
    (is (= :match (:verdict admin)) "within the deadline (8 s): shown")
    (is (= 40 (get-in admin [:seen :page-settled-ms])))
    (is (= 5960 (get-in admin [:seen :visible-after-ms])))
    (is (= 5960 (get-in admin [:seen :looked-for-ms])))
    (is (= :late (get-in guest [:not-corroborated :reason])))
    (is (= "looked until 5.0 s after the page settled; the control appeared 6.0 s after it for admin" (get-in guest [:not-corroborated :text])))
    (is (= 0 (get-in r [:summary :control-denials :demonstrated])))
    (is (= 0 (:exit-code r)) "not corroborated is never a failure")))

;; -----------------------------------------------------------------------------
;; The disabled control (S16, sl-tf6n; Tower's pins P1–P3)
;; -----------------------------------------------------------------------------

(def ^:private disabled-class
  {:desc "rendered, greyed out" :signatures {:web {:element-disabled true}}})

(defn- with-disabled
  "The fixture expectations with the `:denied/disabled` class and the given
   `:cells` rows added (the index no longer vouches; the map order is used)."
  [& rows]
  (-> @expectations
      (assoc-in [:data :denial-classes :denied/disabled] disabled-class)
      (update-in [:data :cells] into rows)
      (assoc :indexed nil :content nil)))

(def ^:private guest-disabled-row
  {:element "Nav.admin-link" :subject :guest :expect :denied/disabled})

(deftest a-control-greyed-out-for-the-stranger-is-a-demonstrated-denial-when-its-user-saw-it-enabled
  ;; the nav renders the admin link for everyone, disabled for a browser that
  ;; is not logged in; the admin sees it enabled — so the guest's disabled
  ;; match is vouched for (pin P2) and counts
  (let [r (run-plan {:guest-sees #{["Nav" "admin-link"]} :disabled-for-guests #{["Nav" "admin-link"]}}
                    {:expectations-override (with-disabled guest-disabled-row)})
        guest (control-of r :guest "Nav.admin-link")
        admin (control-of r :admin "Nav.admin-link")
        rec (first (filter #(and (= "Nav.admin-link" (:control %)) (= :guest (:subject %))) (get-in r [:record :checks])))]
    (is (= [:disabled "Login" 5000] [(get-in guest [:seen :answer]) (get-in guest [:seen :on-page]) (get-in guest [:seen :window-ms])])
        "watched through the quiet period after settle (sl-20ek), seen rendered and never enabled")
    (is (= 0 (get-in guest [:seen :visible-after-ms])) "first seen rendered at the first look")
    (is (= :match (:verdict guest)))
    (is (= {:by [:admin]} (:corroborated guest)) "the admin saw the same control ENABLED")
    (is (nil? (:vacuous guest)))
    (is (= [:present :match] [(get-in admin [:seen :answer]) (:verdict admin)]))
    (is (= {:of 3 :demonstrated 1 :not-corroborated 1 :present 0 :not-reached 0 :vacuous 0 :unobserved 0 :not-run 1}
           (get-in r [:summary :control-denials]))
        "the disabled match is demonstrated; the hand-written absence still vouched for by nobody")
    (is (= :disabled (get-in rec [:seen :answer])) "the record keeps the answer")
    (is (= 0 (:exit-code r)))))

(deftest a-control-disabled-for-everyone-is-shown-to-its-user-and-vouches-for-nothing
  ;; a Save button on an empty form: the admin's SHOWN check sees it disabled
  ;; and is a match (pin P1); the guest's disabled match has no enabled
  ;; witness and is vacuous, saying so (pin P2)
  (let [r (run-plan {:guest-sees #{["Nav" "admin-link"]} :disabled-controls #{["Nav" "admin-link"]}}
                    {:expectations-override (with-disabled guest-disabled-row)})
        guest (control-of r :guest "Nav.admin-link")
        admin (control-of r :admin "Nav.admin-link")]
    (is (= [:disabled :match] [(get-in admin [:seen :answer]) (:verdict admin)]) "shown, disabled: not a broken entitlement")
    (is (= [:disabled :match :nobody-saw-it-enabled] [(get-in guest [:seen :answer]) (:verdict guest) (:vacuous guest)]))
    (is (nil? (:corroborated guest)))
    (is (= {:of 3 :demonstrated 0 :not-corroborated 1 :present 0 :not-reached 0 :vacuous 1 :unobserved 0 :not-run 1}
           (get-in r [:summary :control-denials])))
    (is (= [{:subject :guest :interface :web :reason :nobody-saw-it-enabled :control "Nav.admin-link"}]
           (get-in r [:summary :vacuous-by]))
        "the entry names the control")
    (is (= {:of 2 :shown 1 :not-run 1} (get-in r [:summary :controls-shown])) "the shown check counts as shown")
    (is (= 0 (:exit-code r)) "vacuous never moves the exit code")
    (testing "the console says what was seen"
      (let [text (str/join "\n" (result-view/lines (:record r)))]
        (is (str/includes? text "shown, disabled (on Admin, rendered at 0.0 s, looked 0.6 s) → match"))
        (is (str/includes? text "disabled (on Login, rendered at 0.0 s, watched 5.0 s after settle) → match · VACUOUS (no allowed user saw it enabled)"))
        (is (str/includes? text "control denials demonstrated: 0 of 3; 1 absent, not corroborated (no user was shown Nav.dashboard-link); 1 vacuous; 1 not run"))
        (is (str/includes? text "(guest: no allowed user saw Nav.admin-link enabled)"))))))

(deftest a-control-expected-disabled-and-seen-enabled-is-an-escalation
  (let [r (run-plan {:guest-sees #{["Nav" "admin-link"]}}
                    {:expectations-override (with-disabled guest-disabled-row)})
        guest (control-of r :guest "Nav.admin-link")]
    (is (= [:present :escalation] [(get-in guest [:seen :answer]) (:verdict guest)]))
    (is (= 1 (get-in r [:summary :control-denials :present])))
    (is (= 1 (:exit-code r)))))

(deftest refused-the-wrong-way-is-a-class-mismatch-in-both-directions
  (testing "expected absent (the default), seen rendered-disabled"
    (let [r (run-plan {:guest-sees #{["Nav" "admin-link"]} :disabled-for-guests #{["Nav" "admin-link"]}})
          guest (control-of r :guest "Nav.admin-link")]
      (is (= [:disabled :class-mismatch] [(get-in guest [:seen :answer]) (:verdict guest)]))
      (is (= 1 (:exit-code r)))))
  (testing "expected disabled, seen absent"
    (let [r (run-plan {} {:expectations-override (with-disabled guest-disabled-row)})
          guest (control-of r :guest "Nav.admin-link")]
      (is (= [:absent :class-mismatch] [(get-in guest [:seen :answer]) (:verdict guest)]))
      (is (= 1 (:exit-code r)))))
  (testing "either, declared as a set on the row, matches both ways"
    (let [either (assoc guest-disabled-row :expect #{:denied/absent :denied/disabled})
          seen-disabled (run-plan {:guest-sees #{["Nav" "admin-link"]} :disabled-for-guests #{["Nav" "admin-link"]}}
                                  {:expectations-override (with-disabled either)})
          seen-absent (run-plan {} {:expectations-override (with-disabled either)})]
      (is (= :match (:verdict (control-of seen-disabled :guest "Nav.admin-link"))))
      (is (= :match (:verdict (control-of seen-absent :guest "Nav.admin-link")))))))

(deftest a-control-that-enables-once-the-page-has-loaded-is-present
  ;; pin P3 (c): disabled at the first looks, enabled 100 ms after the page
  ;; opened — the admin's shown check (a 600 ms window) reads :present the
  ;; moment it is enabled; the page settled at 40 ms, so 60 ms into the look
  (let [r (run-plan {:enabled-after-ms {["Nav" "admin-link"] 100}})
        admin (control-of r :admin "Nav.admin-link")]
    (is (= [:present :match] [(get-in admin [:seen :answer]) (:verdict admin)]))
    (is (= 60 (get-in admin [:seen :visible-after-ms])))
    (is (= 0 (:exit-code r)))))

(deftest a-sessions-controls-on-one-page-are-one-visit
  ;; pin P2: the guest's two controls are both looked for on Login
  (let [opens (atom [])
        r (run-plan {:on-open #(swap! opens conj %)})
        [a b] (filter #(and (= :guest (get-in % [:cell :subject])) (get-in % [:cell :element])) (:results r))]
    (is (= ["Nav.admin-link" "Nav.dashboard-link"] [(get-in a [:cell :element]) (get-in b [:cell :element])]))
    (is (= (get-in a [:seen :page-settled-ms]) (get-in b [:seen :page-settled-ms])) "one settled visit shared by both")
    (is (= 4 (count (filter #{"/login"} @opens)))
        "guest: the Login check + ONE visit for its two controls; admin: the recipe's open + the Login check")))

;; -----------------------------------------------------------------------------
;; authenticated-as, the shapes
;; -----------------------------------------------------------------------------

(defn- auth [session & [behavior]]
  (let [{:keys [registry interfaces config]} (app/harness (or behavior {}))]
    (session/authenticated-as {:type :admin :instance :web :session session
                               :interfaces interfaces :registry registry
                               :config config :stepdefs (registry/all-stepdefs)
                               :timing (:timing config) :enforcement (:enforcement config)})))

(deftest authenticated-as-names-what-this-slice-cannot-provision
  (is (= {:unprovisionable {:kind :costume}} (auth {:auth :costume :wears :admin})))
  (is (= {:unprovisionable {:kind :costume-layer}} (auth {:auth {:macro "admin logs in"} :wears :admin})))
  (is (= {:unprovisionable {:kind :undeclared}} (auth nil))))

;; -----------------------------------------------------------------------------
;; Function logins (sl-tf6n, item 5a; Tower's pin P4)
;; -----------------------------------------------------------------------------

(def ^:private fn-calls (atom []))

(defn ^:export token-login
  "A project login function: drives the browser it is handed through the
   fake's form (what a real one would do with a token door or an SSO
   popup). Returns nil, like a login that ends in a click."
  [{:keys [browser base-url] :as call}]
  (swap! fn-calls conj (dissoc call :browser))
  (bp/open-to! browser (str base-url "/login"))
  (bp/fill! browser {:q (app/q "Login" "password")} "correct horse")
  (bp/click! browser {:q (app/q "Login" "submit")})
  nil)

(defn ^:export throwing-login [_]
  (throw (ex-info "the SSO popup never came" {:what :popup})))

(defn ^:export dead-app-login [{:keys [browser base-url]}]
  (bp/open-to! browser (str base-url "/login")))

(deftest a-function-login-is-handed-the-browser-and-fails-only-by-throwing
  (reset! fn-calls [])
  (testing "it is called once with the browser, the type, the instance and the base URL; nil back is a login (pin P4)"
    (let [r (auth {:auth {:fn 'shiftlefter.denials.executor-test/token-login}})]
      (is (contains? r :ok))
      (is (= [{:type :admin :instance :web :base-url "http://fake"}] @fn-calls))
      (is (= {:kind :fn :recipe "shiftlefter.denials.executor-test/token-login" :instance :web}
             (dissoc (get-in r [:ok :login]) :ms)))
      (is (number? (get-in r [:ok :login :ms])))
      (is (= "http://fake/dashboard" (str (bp/get-url (get-in r [:ok :browser])))) "the browser it drove is the session's")))
  (testing "a throw is unprovisioned, by name, with the message"
    (let [r (auth {:auth {:fn 'shiftlefter.denials.executor-test/throwing-login}})]
      (is (= {:kind :fn :recipe "shiftlefter.denials.executor-test/throwing-login" :error "the SSO popup never came"}
             (:unprovisioned r)))
      (is (nil? (get-in r [:unprovisioned :class])) "no class on the throw: a failed login, exit 1")))
  (testing "a namespace that cannot be found is unprovisioned, with Clojure's own words (sl-gv9l J6)"
    (let [r (auth {:auth {:fn 'no.such.ns/login}})]
      (is (= "no.such.ns/login" (get-in r [:unprovisioned :recipe])))
      (is (re-find #"^Failed to load login function namespace no\.such\.ns: Could not locate no/such/ns"
                   (get-in r [:unprovisioned :error]))
          (get-in r [:unprovisioned :error]))))
  (testing "a namespace that loads without the var is unprovisioned, saying so"
    (let [r (auth {:auth {:fn 'shiftlefter.denials.executor-test/no-such-login}})]
      (is (re-find #"no such function shiftlefter.denials.executor-test/no-such-login"
                   (get-in r [:unprovisioned :error])))))
  (testing "a dead app under the function reads UNOBSERVED (:observation), exit 4 — as under a macro"
    (let [r (auth {:auth {:fn 'shiftlefter.denials.executor-test/dead-app-login}} {:refuse-navigation? true})]
      (is (= :fn (get-in r [:unprovisioned :kind])))
      (is (= :observation (get-in r [:unprovisioned :class])))
      (is (= 4 (verdict/exit-code [] [{:status :unprovisioned :unprovisioned (:unprovisioned r)}]))))))

(deftest a-login-function-whose-namespace-fails-to-compile-shows-the-compile-error
  ;; sl-gv9l (b), Warden A29: the compile error was caught and discarded, so
  ;; it read "no such function … is its namespace loaded". Now it is the
  ;; shared loader error (sl-35tc): the wrapper line and its causes.
  (let [dir (java.nio.file.Files/createTempDirectory "sl-gv9l-" (make-array java.nio.file.attribute.FileAttribute 0))
        file (.toFile (.resolve dir "gv9l_broken_login.clj"))]
    (try
      (spit file "(ns gv9l-broken-login)\n(defn login [_] (no-such-helper))\n")
      (let [loader (clojure.lang.DynamicClassLoader. (clojure.lang.RT/baseLoader))
            _ (.addURL loader (.toURL (.toUri dir)))
            r (with-bindings {clojure.lang.Compiler/LOADER loader}
                (auth {:auth {:fn 'gv9l-broken-login/login}}))
            msg (get-in r [:unprovisioned :error])]
        (is (= "gv9l-broken-login/login" (get-in r [:unprovisioned :recipe])))
        (is (str/starts-with? msg "Failed to load login function namespace gv9l-broken-login: Syntax error compiling") msg)
        (is (str/includes? msg "caused by: java.lang.RuntimeException: Unable to resolve symbol: no-such-helper") msg)
        (is (not (str/includes? msg "no such function")) msg))
      (finally
        (.delete file)
        (.delete (.toFile dir))))))

(deftest a-function-login-runs-the-matrix-as-the-type
  (reset! fn-calls [])
  (let [g (assoc-in @glossary [:subjects :admin :session :web :auth] {:fn 'shiftlefter.denials.executor-test/token-login})
        r (run-plan {} {:glossary-override g})
        admin (session-of r :admin)]
    (is (= :provisioned (:status admin)))
    (is (= :fn (get-in admin [:login :kind])))
    (is (= [:match :match :match :match]
           (mapv :verdict (filter #(= :admin (get-in % [:cell :subject])) (:results r))))
        "the admin, logged in by the function, proves at Admin and Dashboard like the macro's admin")
    (is (= 0 (:exit-code r)))
    (is (= 1 (count @fn-calls)) "called once, for the one admin session")))

(deftest an-unknown-recipe-is-unprovisioned-with-the-binding-diagnostic
  (let [r (auth {:auth {:macro "nobody logs in"}})]
    (is (contains? r :unprovisioned))
    (is (= "nobody logs in" (get-in r [:unprovisioned :recipe])))
    (is (string? (get-in r [:unprovisioned :error])))))

(deftest a-passing-recipe-hands-back-the-one-browser-it-opened
  (let [r (auth {:auth {:macro "admin logs in"}})]
    (is (contains? r :ok))
    (is (= :admin (get-in r [:ok :subject])))
    (is (= "admin logs in" (get-in r [:ok :login :recipe])))
    (is (some? (get-in r [:ok :browser])))))

(deftest an-anonymous-session-is-a-fresh-capability-for-the-type
  (let [r (auth {:auth :none})]
    (is (contains? r :ok))
    (is (= :anonymous (get-in r [:ok :login :kind])))
    (is (contains? (get-in r [:ok :ctx]) :cap/web.admin))))

(deftest a-control-whose-locator-matches-two-is-a-named-failure-never-absent
  ;; sl-jmks (Tower's condition 2): a control whose locator matches two
  ;; elements is the glossary's mistake. Read as "not visible" it would be
  ;; a demonstrated denial for the guest — a lie off a binding that names
  ;; two things. It is an unclassified cell with the reason named, counted
  ;; among the failures, and the run fails; the matrix runs on.
  (let [r (run-plan {:ambiguous-elements #{["Nav" "admin-link"]}})
        admin (control-of r :admin "Nav.admin-link")
        guest (control-of r :guest "Nav.admin-link")]
    (doseq [c [admin guest]]
      (is (= :unclassified (:verdict c)) (pr-str (:seen c)))
      (is (= :unclassified (get-in c [:seen :outcome])))
      (is (= :ambiguous-element (get-in c [:seen :unclassified :reason])))
      (is (re-find #"Nav\.admin-link: element matched 2 elements" (get-in c [:seen :unclassified :text]))))
    (is (not-any? #(= :absent (get-in % [:seen :answer])) [admin guest]) "never read as absent")
    (is (= 2 (get-in r [:summary :failures :unclassified])) "both cells counted as failures")
    (is (not-any? #(= :aborted (:status %)) (:sessions r)) "no session aborted: the matrix ran on")
    (is (= 1 (:exit-code r)) "the failed cells turn the run red")
    (testing "the console line names it"
      (is (some #(re-find #"ambiguous: Nav\.admin-link: element matched 2 elements" %)
                (result-view/lines (:record r)))))))

;; -----------------------------------------------------------------------------
;; sl-fdv7: a page's controls are timed on ONE clock, from the page settle
;; -----------------------------------------------------------------------------

(deftest grouped-controls-are-timed-from-the-page-settle-not-from-their-own-start
  ;; The Warden's timeline, moved past the quiet period (sl-20ek: a refused
  ;; control is watched 5 s after its settle, so a late sighting needs the
  ;; render later than that, and a deadline to match). Both links render
  ;; 6 s after the page opens, for everyone who would see them. On the
  ;; scripted clock the page settles at 40 ms. Looked for one after
  ;; another, the admin found B (the dashboard link) "at once" after
  ;; waiting for A, and that 0 ms sighting vouched for the guest's look at
  ;; B. With the joint poll every control is looked for from the settle:
  ;; the guest watches A and B 0–5 s after it, the admin sees both at
  ;; 5.96 s — after the guest's watch had ended, so the sightings vouch for
  ;; nothing.
  (let [x (-> @expectations
              (assoc-in [:data :allowed "Nav.dashboard-link"] #{:admin :member})
              (update-in [:data :cells] (fn [cells] (vec (remove #(= "Nav.dashboard-link" (:element %)) cells))))
              (assoc :indexed nil :content nil))
        r (run-plan {:late-controls {["Nav" "admin-link"] 6000 ["Nav" "dashboard-link"] 6000}}
                    {:expectations-override x :timing {:deadline-ms 8000 :interval-ms 10 :settle-ms 40}})
        admin-a (control-of r :admin "Nav.admin-link")
        admin-b (control-of r :admin "Nav.dashboard-link")
        guest-a (control-of r :guest "Nav.admin-link")
        guest-b (control-of r :guest "Nav.dashboard-link")]
    (is (= :match (:verdict admin-a)))
    (is (= :match (:verdict admin-b)))
    (is (= 5960 (get-in admin-a [:seen :visible-after-ms])) "A: 5.96 s after the settle")
    (is (= 5960 (get-in admin-b [:seen :visible-after-ms])) "B: the same 5.96 s — the same clock, the same render")
    (testing "the guest's two looks ran side by side, both from the settle"
      (is (= 5000 (get-in guest-a [:seen :looked-for-ms])))
      (is (= 5000 (get-in guest-b [:seen :looked-for-ms])) "B's last look at its window's end, not after A's"))
    (is (= :match (:verdict guest-b)) "absent, as the guest saw it")
    (is (= :late (get-in guest-b [:not-corroborated :reason]))
        "the sighting came after the guest's look at B had ended: it vouches for nothing")
    (is (= "looked until 5.0 s after the page settled; the control appeared 6.0 s after it for admin"
           (get-in guest-b [:not-corroborated :text])))
    (is (= 0 (get-in r [:summary :control-denials :demonstrated])) "zero demonstrated")
    (testing "condition 3: the group's longest cycle rides every control's record"
      (is (number? (get-in admin-b [:seen :cycle-ms])))
      (is (= 0 (get-in guest-b [:seen :cycle-ms])) "the scripted clock moves only when the poll sleeps"))))

(deftest a-control-shown-at-first-look-after-refused-siblings-still-vouches
  ;; Example 09's case (sl-fdv7, the over-correction the joint poll
  ;; repairs): the guest refused Nav.admin-link and Nav.dashboard-link on
  ;; one page; looked for one after another, the second look began only
  ;; after the first one's whole window. With the joint poll both looks
  ;; span the same window from the settle, and the admin's sighting at its
  ;; first look (0 ms) vouches for the guest's absence.
  (let [r (run-plan {})
        guest-a (control-of r :guest "Nav.admin-link")
        guest-b (control-of r :guest "Nav.dashboard-link")
        admin-a (control-of r :admin "Nav.admin-link")]
    (is (= 0 (get-in admin-a [:seen :visible-after-ms])) "seen at the first look, from the settle")
    (is (= (get-in guest-a [:seen :looked-for-ms]) (get-in guest-b [:seen :looked-for-ms]))
        "the siblings' looks end together: neither waited for the other")
    (is (= {:by [:admin]} (:corroborated guest-a)))))

;; -----------------------------------------------------------------------------
;; sl-b2fz: a failed control read is a failure, never demonstrated absence
;; -----------------------------------------------------------------------------

(defn- guest-sees-the-link [behavior]
  ;; the guest's nav renders Nav.admin-link (so its visibility read is
  ;; true and the enabled read is reached); the admin is the witness
  (run-plan (merge {:guest-sees #{["Nav" "admin-link"]}} behavior)))

(deftest a-failed-enabled-read-is-a-named-failure-never-a-demonstrated-absence
  (testing "visible, then a second match before the enabled read: ambiguous, not absent"
    (let [r (guest-sees-the-link {:guest-enabled-throws {["Nav" "admin-link"] :ambiguous}})
          guest (control-of r :guest "Nav.admin-link")
          admin (control-of r :admin "Nav.admin-link")]
      (is (= :match (:verdict admin)) "the admin, a clean witness, saw it")
      (is (= :unclassified (:verdict guest)) (pr-str (:seen guest)))
      (is (= :ambiguous-element (get-in guest [:seen :unclassified :reason])))
      (is (not= :absent (get-in guest [:seen :answer])))
      (is (= 0 (get-in r [:summary :control-denials :demonstrated])) "zero demonstrated")
      (is (= 1 (:exit-code r)))))
  (testing "a driver answer that is not absence: a failed read"
    (let [r (guest-sees-the-link {:guest-enabled-throws {["Nav" "admin-link"] :driver-error}})
          guest (control-of r :guest "Nav.admin-link")]
      (is (= :unclassified (:verdict guest)) (pr-str (:seen guest)))
      (is (= :observation-failed (get-in guest [:seen :unclassified :reason])))
      (is (re-find #"Nav\.admin-link: the look failed — enabled\? .*unknown error" (get-in guest [:seen :unclassified :text])))
      (is (= 0 (get-in r [:summary :control-denials :demonstrated])))
      (is (= 1 (get-in r [:summary :failures :unclassified])) "counted among the failures")
      (is (not-any? #(= :aborted (:status %)) (:sessions r)) "the matrix ran on")
      (is (= 1 (:exit-code r)))
      (testing "the console line names it"
        (is (some #(re-find #"look failed: Nav\.admin-link: the look failed" %) (result-view/lines (:record r)))))))
  (testing "the same on the visibility read"
    (let [r (run-plan {:guest-visible-throws {["Nav" "admin-link"] :driver-error}})
          guest (control-of r :guest "Nav.admin-link")]
      (is (= :observation-failed (get-in guest [:seen :unclassified :reason])) (pr-str (:seen guest)))
      (is (= 0 (get-in r [:summary :control-denials :demonstrated])))
      (is (= 1 (:exit-code r))))))

;; -----------------------------------------------------------------------------
;; sl-59jn: a Playwright look that timed out is a failed look, never absence
;; -----------------------------------------------------------------------------

(deftest a-playwright-timeout-is-a-failed-look-never-a-demonstrated-denial
  (doseq [[label behavior] [["on the visibility read" {:guest-visible-throws {["Nav" "admin-link"] :pw-timeout}}]
                            ["on the enabled read"    {:guest-sees #{["Nav" "admin-link"]}
                                                       :guest-enabled-throws {["Nav" "admin-link"] :pw-timeout}}]]]
    (testing label
      (let [r (run-plan behavior)
            guest (control-of r :guest "Nav.admin-link")]
        (is (= :unclassified (:verdict guest)) (pr-str (:seen guest)))
        (is (= :observation-failed (get-in guest [:seen :unclassified :reason])))
        (is (re-find #"Nav\.admin-link: the look failed — .*TimeoutError" (str (get-in guest [:seen :unclassified :text]))))
        (is (not= :absent (get-in guest [:seen :answer])))
        (is (= 0 (get-in r [:summary :control-denials :demonstrated])) "nothing demonstrated from a look that never answered")
        (is (= 1 (get-in r [:summary :failures :unclassified])) "counted among the failures")
        (is (= 1 (:exit-code r)))
        (is (some #(re-find #"look failed: Nav\.admin-link: the look failed — .*TimeoutError" %)
                  (result-view/lines (:record r))))))))

;; -----------------------------------------------------------------------------
;; sl-t7l1: a page that moves on mid-window is a lost window, never a verdict
;; -----------------------------------------------------------------------------

(deftest a-page-that-moves-on-while-its-controls-are-looked-for-credits-nothing
  ;; The guest's Login visit settles at 40 ms; its two refused controls are
  ;; then looked for 40–80 ms. 60 ms after Login opened (20 ms into the
  ;; window) the app sends the guest elsewhere by itself. Login declares NO
  ;; landmark (address-only, Tower's condition): the re-check is the visit's
  ;; recognizer, so it is the address that is checked again — and it is the
  ;; address that left. (A landmark page is checked by address AND landmark
  ;; by the same recognizer, `observe/recognized`, pinned in observe_test.)
  (testing "absences on a page that left: discarded, never demonstrated"
    (let [r (run-plan {:guest-redirect {"/login" {:after 60 :to "/elsewhere" :shows #{}}}})
          guest (control-of r :guest "Nav.admin-link")]
      (is (= :unclassified (:verdict guest)) (pr-str (:seen guest)))
      (is (= :page-lost (get-in guest [:seen :unclassified :reason])))
      (is (= "http://fake/elsewhere" (get-in guest [:seen :unclassified :url])) "the record names where the browser was")
      (is (re-find #"^Login was no longer showing at the last look" (get-in guest [:seen :unclassified :text]))
          "and the page it lost")
      (is (= 0 (get-in r [:summary :control-denials :demonstrated])) "neither denial credited")
      (is (= 1 (:exit-code r)) "a counted failure")
      (is (some #(re-find #"page lost: Login was no longer showing" %) (result-view/lines (:record r))))))
  (testing "a same-selector control shown on the page it went to: no escalation credited to Login"
    (let [r (run-plan {:guest-redirect {"/login" {:after 60 :to "/elsewhere" :shows #{["Nav" "admin-link"]}}}})
          guest (control-of r :guest "Nav.admin-link")]
      (is (= :unclassified (:verdict guest)) (pr-str (:seen guest)))
      (is (= :page-lost (get-in guest [:seen :unclassified :reason])))
      (is (= 0 (get-in r [:summary :failures :escalation])) "not an escalation")))
  (testing "a page that stays: the group is unchanged (the matching run)"
    (let [r (run-plan {})]
      (is (not-any? #(= :page-lost (get-in % [:seen :unclassified :reason])) (:results r)))
      (is (= 0 (:exit-code r))))))

;; -----------------------------------------------------------------------------
;; sl-zmch: the run's abort stops the matrix
;; -----------------------------------------------------------------------------

(defmacro ^:private with-run [& body]
  `(do (abort/begin-run!)
       (try ~@body (finally (abort/end-run!)))))

(deftest an-abort-requested-before-the-matrix-opens-no-session
  (with-run
    (abort/request!)
    (let [r (run-plan {})]
      (is (= 0 @(get-in r [:harness :created])) "no browser opened")
      (is (every? #(= :aborted (:status %))
                  (filter #(#{:aborted :provisioned :unprovisioned} (:status %)) (:sessions r))))
      (is (some #(re-find #"run aborted \(Ctrl-C or sl daemon abort\) before this session started"
                          (str (get-in % [:aborted :error])))
                (:sessions r)))
      (is (not-any? #(= :unprovisioned (:status %)) (:sessions r)) "no login reads as failed")
      (is (= 4 (:exit-code r))))))

(deftest an-abort-during-a-login-is-an-aborted-session-never-a-failed-login
  (with-run
    ;; the admin's recipe opens Login: the abort lands there, the macro's
    ;; remaining steps are skipped at the step boundary
    (let [r (run-plan {:on-open (fn [path] (when (= "/login" path) (abort/request!)))})
          statuses (into {} (map (juxt :subject :status)) (:sessions r))]
      (is (not-any? #(= :unprovisioned %) (vals statuses)) (pr-str statuses))
      (is (some #(re-find #"run aborted" (str (get-in % [:aborted :error]))) (:sessions r)))
      (is (= 4 (:exit-code r))))))

(deftest an-abort-between-two-checks-of-a-session-stops-it-there
  (with-run
    ;; the guest's first check is its first page visit; the abort lands on
    ;; that open, so its next group never runs
    (let [opens (atom 0)
          r (run-plan {:on-open (fn [_] (when (= 1 (swap! opens inc)) (abort/request!)))})
          aborted (filter #(= :aborted (:status %)) (:sessions r))]
      (is (seq aborted))
      (is (some #(some? (get-in % [:aborted :at])) aborted) "the record says where it stopped")
      (is (every? #(or (:vacuous %) (not= :match (:verdict %))) (:results r))
          "nothing it judged before the stop counts")
      (is (= 4 (:exit-code r))))))

;; -----------------------------------------------------------------------------
;; sl-jbuz: a browser that cannot be started is a dead driver, exit 4
;; -----------------------------------------------------------------------------

(defn ^:export interrupted-login [_]
  (throw (InterruptedException. "interrupted mid-login")))

(deftest a-browser-that-cannot-start-is-unobserved-never-a-failed-login
  (testing "anonymous, macro and fn logins alike"
    (let [g (-> @glossary
                (assoc-in [:subjects :member :session] {:web {:auth {:fn 'shiftlefter.denials.executor-test/token-login}}})
                ;; the member's costume layer would make it unprovisionable first
                (update-in [:subjects :member] dissoc :wears))
          r (run-plan {:launch-fails? true} {:glossary-override g})
          by (into {} (map (juxt :subject identity)) (:sessions r))]
      (doseq [[t kind] [[:guest :anonymous] [:admin :macro] [:member :fn]]]
        (let [s (by t)]
          (is (= :unprovisioned (:status s)) (pr-str t s))
          (is (= [kind :observation :launch] ((juxt :kind :class :stage) (:unprovisioned s))) (pr-str t))))
      (is (= 4 (:exit-code r)) "a dead driver degrades the run; nothing about the app")
      (is (some #(re-find #"UNOBSERVED \(the browser could not be started; degrades the run, exit 4\)" %)
                (result-view/lines (:record r))))
      (is (some #(re-find #"logins failed 0" %) (result-view/lines (:record r))))))
  (testing "the other side (Tower's condition): a recipe step failing on a live browser is still a failed login, exit 1"
    (let [r (run-plan {:never-log-in? true})
          admin (session-of r :admin)]
      (is (not= :launch (get-in admin [:unprovisioned :stage])))
      (is (= 1 (:exit-code r)) "a login the app answered and refused"))))

;; -----------------------------------------------------------------------------
;; sl-d7ob (a): an interrupt inside a login function is a stopped run
;; -----------------------------------------------------------------------------

(deftest an-interrupted-login-function-is-aborted-never-a-failed-login
  (let [g (assoc-in @glossary [:subjects :admin :session :web :auth] {:fn 'shiftlefter.denials.executor-test/interrupted-login})
        r (try (run-plan {} {:glossary-override g})
               (finally (Thread/interrupted)))
        admin (session-of r :admin)]
    (is (= :aborted (:status admin)) (pr-str admin))
    (is (re-find #"interrupted during this type's login" (str (get-in admin [:aborted :error]))))
    (is (= 4 (:exit-code r)))))

;; -----------------------------------------------------------------------------
;; sl-i5a2 — a toast over the content
;; -----------------------------------------------------------------------------

(defn- guest-forbidden-at-admin
  "The fixture expectations with one page row: the guest is refused Admin
   in place, by the Forbidden notice."
  []
  (-> @expectations
      (update-in [:data :cells] conj {:region "Admin" :subject :guest :expect :denied/forbidden})
      (assoc :indexed nil :content nil)))

(deftest a-refusal-shown-over-the-page-s-own-landmark-is-unclassified-never-demonstrated
  ;; Chair 11-22 19:25: plain unclassified when the page's landmark and an
  ;; in-page refusal both show — the safe floor
  (let [toast (fn [extra] {:guest-toast {"/admin" (merge {:content #{["Admin" "user-table"]}
                                                          :notice ["Forbidden" "notice"]}
                                                         extra)}})
        x (guest-forbidden-at-admin)]
    (testing "the toast over the content, at every look: unclassified, named, a counted failure"
      (let [r (run-plan (toast {}) {:expectations-override x})
            seen (seen-at r "Admin" :guest)]
        (is (= :unclassified (:outcome seen)))
        (is (= {:reason :landmark-and-refusal :refusal :denied/forbidden :url "http://fake/admin"
                :text "the page's landmark and refusal :denied/forbidden were both showing"}
               (:unclassified seen)))
        (is (= :unclassified (get (verdicts r) ["Admin" :guest nil])) "never a match, never an escalation")
        (is (= 1 (get-in r [:summary :failures :unclassified])))
        (is (= {:of 5 :demonstrated 1 :vacuous 0 :unobserved 0 :not-run 3} (get-in r [:summary :page-denials]))
            "not demonstrated: only the guest's Dashboard denial counts")
        (is (= 1 (:exit-code r)))
        (is (= "landmark and refusal: the page's landmark and refusal :denied/forbidden were both showing"
               (result-view/seen-text {:seen seen :page "Admin"})))))
    (testing "under a base path (sl-5tam): the same toast at base + door is unclassified, at the joined address"
      (let [r (run-plan (assoc (toast {}) :mount "/app") {:expectations-override x})
            seen (seen-at r "Admin" :guest)]
        (is (= [:unclassified :landmark-and-refusal "http://fake/app/admin"]
               [(:outcome seen) (get-in seen [:unclassified :reason]) (get-in seen [:unclassified :url])]))
        (is (= 1 (:exit-code r)))))
    (testing "the notice alone at the door: the in-page refusal, demonstrated, as before"
      (let [r (run-plan {:guest-toast {"/admin" {:content #{} :notice ["Forbidden" "notice"]}}}
                        {:expectations-override x})]
        (is (= :match (get (verdicts r) ["Admin" :guest nil])))
        (is (nil? (:flash (seen-at r "Admin" :guest))))
        (is (= 0 (:exit-code r)))))
    (testing "the content taken away under the notice: the refusal, with the flash record (C2, recording only)"
      (let [r (run-plan (toast {:content-until 30}) {:expectations-override x})
            seen (seen-at r "Admin" :guest)]
        (is (= [:named :denied/forbidden :match]
               [(:outcome seen) (:answer seen) (get (verdicts r) ["Admin" :guest nil])]))
        (is (= 0 (get-in seen [:flash :landmark-seen-at])))
        (is (= (:first-seen-ms seen) (get-in seen [:flash :refusal-first-seen-at])))
        (is (= 0 (:exit-code r)))))))

;; -----------------------------------------------------------------------------
;; An application mounted under a base path (sl-5tam, sl-4mmk): the matrix
;; navigates to base + door, and judges that same location
;; -----------------------------------------------------------------------------

(def ^:private mount {:mount "/app"})

(deftest under-a-base-path-the-fixture-plan-reads-as-it-does-at-the-root
  ;; allowed visits with a landmark (Admin, Dashboard) and denied ones
  ;; redirected to Login, the macro's login through the named location
  (let [root-run (run-plan)
        r (run-plan mount)]
    (is (= "http://fake/app" (get-in r [:harness :interfaces :web :config :base-url])))
    (is (= (verdicts root-run) (verdicts r)) "every verdict as at the root")
    (is (= :denied/redirect (:answer (seen-at r "Admin" :guest))))
    (is (= [:let-in :landmark] ((juxt :answer :grade) (seen-at r "Admin" :admin))))
    (is (= "http://fake/app/admin" (:last-url (seen-at r "Admin" :admin))))
    (is (= {:of 5 :demonstrated 2 :vacuous 0 :unobserved 0 :not-run 3} (get-in r [:summary :page-denials])))
    (is (= {:of 7 :let-in 4 :not-run 3} (get-in r [:summary :allowed])))
    (is (= 0 (:exit-code r)))))

(deftest under-a-base-path-the-anonymous-browser-let-into-admin-is-still-an-escalation
  (let [r (run-plan (assoc mount :escalate? true))]
    (is (= :escalation (get (verdicts r) ["Admin" :guest nil])))
    (is (= {:of 5 :demonstrated 1 :vacuous 0 :unobserved 0 :not-run 3} (get-in r [:summary :page-denials])))
    (is (= 1 (:exit-code r)))))

(defn- address-only-plan
  "Fable's reproduction (sl-4mmk): a refusal class decided by the address
   alone (`signature`), Admin allowed only to a type with no session, so
   no allowed check runs and the denial checks are all the run does."
  [signature]
  {:glossary-override (assoc @glossary :subjects {:guest {:desc "Unauthenticated visitor"
                                                          :session {:web {:auth :none}}}
                                                  :bot {:desc "Staff; no session declared yet"}})
   :expectations-override {:data {:expectations/version 1
                                  :default {:expect :denied/gone :element :denied/absent}
                                  :denial-classes {:denied/gone {:desc "the address left the page"
                                                                 :signatures {:web signature}}
                                                   :denied/absent {:desc "affordance not rendered"
                                                                   :signatures {:web {:element-absent true}}}}
                                  :allowed {"Admin" #{:bot}}}
                           :indexed nil :content nil}})

(deftest under-a-base-path-an-address-only-refusal-is-never-read-off-the-page-itself
  (doseq [[label signature] [[":url-not :region" {:url-not :region}]
                             [":url-not \"/admin\"" {:url-not "/admin"}]]]
    (testing (str label ", the app SERVES Admin to the guest: an escalation, exit 1 (before sl-5tam: exit 0, 1 of 1 demonstrated)")
      (let [r (run-plan (assoc mount :escalate? true) (address-only-plan signature))]
        (is (= :escalation (get (verdicts r) ["Admin" :guest nil])))
        (is (= 0 (get-in r [:summary :page-denials :demonstrated])))
        (is (= 1 (:exit-code r)))))
    (testing (str label ", the app redirects the guest to /app/login: demonstrated, exit 0")
      (let [r (run-plan mount (address-only-plan signature))]
        (is (= :match (get (verdicts r) ["Admin" :guest nil])))
        (is (= :denied/gone (:answer (seen-at r "Admin" :guest))))
        (is (= "http://fake/app/login" (:last-url (seen-at r "Admin" :guest))))
        (is (= 1 (get-in r [:summary :page-denials :demonstrated])))
        (is (= 0 (:exit-code r)))))))

;; -----------------------------------------------------------------------------
;; sl-20ek — a refused control is watched a quiet period after its page settles
;; -----------------------------------------------------------------------------

(def ^:private slow-deadline
  "A deadline past the 3 s render below, so the admin's shown check sees it."
  {:timing {:deadline-ms 4000 :interval-ms 10 :settle-ms 40}})

(deftest a-refused-control-is-watched-the-whole-quiet-period-after-settle
  ;; the Chair, 11-22 22:13 (the stopgap for sl-ojk5): judge a negative
  ;; control only after a fixed quiet period after the page settles; it
  ;; must stay negative throughout
  (testing "the app renders the control for EVERY browser, the guest included, 3 s after the page opens: the guest was shown it — an escalation, never a quiet pass"
    (let [r (run-plan {:guest-sees #{["Nav" "admin-link"]} :late-controls {["Nav" "admin-link"] 3000}} slow-deadline)
          guest (control-of r :guest "Nav.admin-link")]
      (is (= executor/negative-control-quiet-ms 5000) "one named constant")
      (is (= [:present :escalation] [(get-in guest [:seen :answer]) (:verdict guest)]))
      (is (= 2960 (get-in guest [:seen :visible-after-ms])) "seen 2.96 s after the guest's own settle, inside the watch")
      (is (= 1 (get-in r [:summary :failures :escalation])))
      (is (= 1 (:exit-code r)))))
  (testing "disabled for a while, then enabled at 3 s: one enabled look is a sighting"
    (let [r (run-plan {:guest-sees #{["Nav" "admin-link"]} :enabled-after-ms {["Nav" "admin-link"] 3000}}
                      (assoc slow-deadline :expectations-override (with-disabled guest-disabled-row)))
          guest (control-of r :guest "Nav.admin-link")]
      (is (= [:present :escalation] [(get-in guest [:seen :answer]) (:verdict guest)]))
      (is (= 1 (:exit-code r)))))
  (testing "several refused controls on one page wait the period ONCE (the joint poll), and the record states it"
    (let [r (run-plan)
          a (control-of r :guest "Nav.admin-link")
          b (control-of r :guest "Nav.dashboard-link")]
      (is (= [:absent 5000 5000] [(get-in a [:seen :answer]) (get-in a [:seen :window-ms]) (get-in a [:seen :looked-for-ms])]))
      (is (= [5000 5000] [(get-in b [:seen :window-ms]) (get-in b [:seen :looked-for-ms])])
          "B ended at 5 s too, not at 10 s: side by side, one wait")
      (is (= (get-in a [:seen :looks]) (get-in b [:seen :looks])))
      (is (= 5000 (get-in r [:timings :web :quiet-ms])))
      (is (= 5000 (get-in r [:record :timing :web :quiet-ms])) "the record says how long")))
  (testing "a page with no refused control does not wait: the admin's shown check ends at its sighting"
    (let [r (run-plan)
          admin (control-of r :admin "Nav.admin-link")]
      (is (= [:present 0] [(get-in admin [:seen :answer]) (get-in admin [:seen :looked-for-ms])])))))

;; An address the browser reports that java.net.URI refuses (sl-u4nl, the
;; Warden's A09): the few characters WHATWG leaves raw are percent-encoded
;; for the comparison only; an address still unreadable is a failed look
;; -----------------------------------------------------------------------------

(def ^:private warden-query
  "The Warden's address (pass 3, A09), as both backends report it."
  "?q=a|b{c}^d")

(defn- reported-with [suffix] {:report-url #(str % suffix)})

(deftest a-reported-address-uri-refuses-is-still-read-against-the-door
  (doseq [[label signature] [[":url-not :region" {:url-not :region}]
                             [":url-not \"/admin\"" {:url-not "/admin"}]]]
    (testing (str label ", the app SERVES Admin to the guest at /admin" warden-query
                  ": an escalation, exit 1 (before sl-u4nl: exit 0, 1 of 1 demonstrated)")
      (let [r (run-plan (merge {:escalate? true} (reported-with warden-query)) (address-only-plan signature))]
        (is (= :escalation (get (verdicts r) ["Admin" :guest nil])) (pr-str (seen-at r "Admin" :guest)))
        (is (= :let-in (:answer (seen-at r "Admin" :guest))))
        (is (= (str "http://fake/admin" warden-query) (:last-url (seen-at r "Admin" :guest)))
            "the record shows the address exactly as the browser reported it")
        (is (= 0 (get-in r [:summary :page-denials :demonstrated])))
        (is (= 1 (:exit-code r)))))
    (testing (str label ", a real redirect to /login" warden-query ": demonstrated, exit 0")
      (let [r (run-plan (reported-with warden-query) (address-only-plan signature))]
        (is (= :match (get (verdicts r) ["Admin" :guest nil])))
        (is (= :denied/gone (:answer (seen-at r "Admin" :guest))))
        (is (= (str "http://fake/login" warden-query) (:last-url (seen-at r "Admin" :guest))))
        (is (= 0 (:exit-code r)))))))

(deftest the-fixture-plan-reads-the-same-when-every-address-carries-the-warden-query
  ;; recognition (address and landmark), the Login refusal region, the
  ;; macro's login: all through the same comparison
  (let [root-run (run-plan)
        r (run-plan (reported-with warden-query))]
    (is (= (verdicts root-run) (verdicts r)) "every verdict as without the query")
    (is (= [:let-in :landmark] ((juxt :answer :grade) (seen-at r "Admin" :admin))))
    (is (= 0 (:exit-code r)))))

(deftest an-address-nothing-can-read-is-a-failed-look-never-a-demonstrated-denial
  (doseq [[label report] [["a raw space (no browser reports one)" #(str % "?q=a b")]
                          ["about:blank, an address with no path" (constantly "about:blank")]]
          [sig-label signature] [[":url-not :region" {:url-not :region}]
                                 [":url-not \"/admin\"" {:url-not "/admin"}]]]
    (testing (str label ", " sig-label ": unclassified, exit 1, 0 demonstrated")
      (let [r (run-plan {:report-url report} (address-only-plan signature))
            seen (seen-at r "Admin" :guest)]
        (is (= :unclassified (get (verdicts r) ["Admin" :guest nil])) (pr-str seen))
        (is (= :observation-failed (get-in seen [:unclassified :reason])))
        (is (re-find #"the address .* the look failed" (str (get-in seen [:unclassified :text]))))
        (is (= 0 (get-in r [:summary :page-denials :demonstrated])))
        (is (= 1 (:exit-code r)))))))
