(ns shiftlefter.denials.result-view-test
  "sl-5ns1 — the console block of a matrix RUN, read off THE RECORD
   (sl-beaw, S23): header naming the group, the bounds first, the sessions
   with their login result, one line per check with the proving marks and
   the vacuity, the unclassified visits in S12's two shapes, the headline
   ratio with page denials and control checks apart (pin P4); the one-line
   skipped and not-run shapes; the aborted block."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.denials.record :as record]
            [shiftlefter.denials.result-view :as view]))

(def ^:private bounds
  {:regions-no-door ["Forbidden" "Nav"] :components-no-door [] :unmeasured ["Reports"]
   :no-allowed-type [] :address-only [{:page "Dashboard" :interface :web}]
   :underivable-no-instance ["Article"] :unprovisionable [:bot]
   :no-proving-page []
   :interfaces [:web]
   :interface-sentence "web UI route guards and element presence probed; the API is not"
   :object-sentence "object level: NOT tested" :circumstance nil
   :flash-sentence "The matrix does not check for flashes: a page seen before its refusal is recorded when it is seen, and seeing none proves nothing; flash checks belong in explicit regression tests."
   :scope "Page and control level. It shows what the page offers each user, not what the server would do if asked. It does not yet test whether one user can reach another user's data, and it does not test the API."})

(defn- check
  "A record check: a page check when `kind` is :allowed/:denial, a control
   check (`<region>.admin-link`) when :shown/:refusal."
  [region subject kind expected seen verdict & {:as more}]
  (merge (cond-> {:check kind :subject subject :interface :web :expected expected
                  :expected-from :allowed :expected-at 9 :seen seen :verdict verdict}
           (contains? #{:allowed :denial} kind) (assoc :page region :door (str "/" (str/lower-case region)))
           (contains? #{:shown :refusal} kind) (assoc :control (str region ".admin-link") :on-page (:on-page seen)))
         more))

(def ^:private result
  {:page-denials {:of 3 :demonstrated 1 :vacuous 1}
   :control-denials {:of 2 :demonstrated 1 :not-corroborated 1 :present 0 :not-reached 0 :vacuous 0}
   :not-corroborated-by [{:element "Side.admin-link" :interface :web :reason :nobody-shown :text nil}]
   :controls-shown {:of 1 :shown 1}
   :allowed {:of 3 :let-in 2}
   :failures {:escalation 0 :broken-entitlement 0 :class-mismatch 0 :unclassified 2 :unobserved 0}
   :vacuous-by [{:subject :member :interface :web :reason :never-seen-logged-in}]
   :unprovisioned 1 :unprovisionable 2 :aborted 0
   :exit-code 1})

(def ^:private section
  {:status :ran
   :group "fixture"
   :bounds bounds
   :timing {:web {:deadline-ms 3000 :interval-ms 100 :settle-ms 500 :quiet-ms 5000}}
   :sessions [{:subject :guest :interface :web :auth :none :status :provisioned :login {:kind :anonymous :ms 120}}
              {:subject :member :interface :web :auth :costume :status :unprovisionable :unprovisionable {:kind :costume}}
              {:subject :admin :interface :web :auth {:macro "admin logs in"} :status :unprovisioned
               :unprovisioned {:kind :macro :recipe "admin logs in" :step ":admin clicks Login.submit" :error "not interactable"}}
              {:subject :bot :interface nil :status :unprovisionable :unprovisionable {:kind :no-session}}]
   :pages [] :controls []
   :checks [(check "Admin" :guest :denial :denied/redirect
                   {:outcome :named :answer :denied/redirect :first-seen-ms 210 :settled-ms 710} :match)
            (check "Login" :guest :allowed :allowed
                   {:outcome :named :answer :let-in :grade :landmark :first-seen-ms 0 :settled-ms 500} :match)
            (check "Nav" :guest :refusal :denied/absent
                   {:outcome :named :answer :absent :on-page "Login" :window-ms 500}
                   :match :corroborated {:by [:admin]})
            (check "Side" :guest :refusal :denied/absent
                   {:outcome :named :answer :absent :on-page "Login" :window-ms 500}
                   :match :not-corroborated {:reason :nobody-shown})
            (check "Reports" :guest :denial :denied/redirect
                   {:outcome :unclassified :elapsed-ms 3000
                    :unclassified {:reason :nothing-declared :url "http://h/error"}} :unclassified)
            (check "Admin" :member :denial :denied/forbidden
                   {:outcome :named :answer :let-in :grade :landmark :first-seen-ms 100 :settled-ms 600}
                   :escalation :caveat :never-seen-logged-in)
            (check "Login" :member :denial :denied/cancelled
                   {:outcome :named :answer :denied/cancelled :first-seen-ms 0 :settled-ms 500}
                   :match :vacuous :never-seen-logged-in)
            (check "Dashboard" :member :allowed :allowed
                   {:outcome :unclassified :elapsed-ms 3000
                    :unclassified {:reason :never-settled :seen [{:at 200 :answer :let-in} {:at 900 :answer :denied/redirect}]}}
                   :unclassified)
            (check "Admin" :admin :allowed :allowed
                   {:outcome :named :answer :let-in :grade :landmark :first-seen-ms 0 :settled-ms 500}
                   :match :proves :first)
            (check "Nav" :admin :shown :present
                   {:outcome :named :answer :present :on-page "Admin" :visible-after-ms 0 :window-ms 3000} :match)
            (check "Admin" :admin :allowed :allowed
                   {:outcome :named :answer :let-in :grade :landmark :first-seen-ms 0 :settled-ms 500}
                   :match :proves :last :revisit true)]
   :summary {}
   :result result
   :warnings [] :errors []})

(def ^:private lines (view/lines section))
(def ^:private text (str/join "\n" lines))

(defn- index-of [needle] (first (keep-indexed (fn [i l] (when (str/includes? l needle) i)) lines)))

(deftest the-fixture-is-a-valid-record
  (is (record/valid? section) (record/explain section)))

(deftest the-order-header-bounds-sessions-checks-unclassified-summary
  (is (= "derived denials (run, inside setup group \"fixture\"):" (first lines)))
  (is (not (str/includes? text "WARNING")) "no proving page is a planning error now, never a warning here")
  (let [idx (mapv index-of ["  bounds:"
                            "  sessions (type · instance · result):"
                            "  checks (page/element · subject · expected · seen · verdict), in session order:"
                            "  unclassified:"
                            "  summary: page denials demonstrated"])]
    (is (every? some? idx) text)
    (is (apply < idx) "bounds, then anything that counts"))
  (testing "the scope line (S25) is the last bounds line, verbatim"
    (let [sessions-at (index-of "  sessions (type · instance · result):")]
      (is (= (str "    " (:scope bounds)) (nth lines (dec sessions-at)))))))

(deftest the-sessions-say-how-each-logged-in-or-did-not
  (is (str/includes? text "    guest     web       anonymous browser (0.1 s)"))
  (is (str/includes? text "    member    web       unprovisionable (:auth :costume — the costume layer arrives in 0.5.9)"))
  (is (str/includes? text "    admin     web       UNPROVISIONED (fails the run): \"admin logs in\" failed at \":admin clicks Login.submit\" — not interactable"))
  (is (str/includes? text "    bot       —         unprovisionable (no login declared)"))
  (testing "a login the app never answered (sl-c809, pin P2): no 'fails the run'"
    (is (= "UNOBSERVED (the app never answered the login; degrades the run, exit 4): \"admin logs in\" failed at \":admin opens the browser to Login\" — SUT unreachable: ERR_CONNECTION_REFUSED for http://fake/login"
           (view/login-result-text {:status :unprovisioned
                                    :unprovisioned {:kind :macro :recipe "admin logs in" :step ":admin opens the browser to Login"
                                                    :error "SUT unreachable: ERR_CONNECTION_REFUSED for http://fake/login" :class :observation}}))))
  (testing "a session the executor's throw ended (sl-beaw, pin P1)"
    (is (= "ABORTED (degrades the run, exit 4): clojure.lang.ExceptionInfo: the app fell over — at Dashboard · admin — in shiftlefter.denials.executor$run_session.invoke (line 123)"
           (view/login-result-text {:status :aborted
                                    :aborted {:error "the app fell over" :class "clojure.lang.ExceptionInfo"
                                              :at {:page "Dashboard" :subject :admin}
                                              :frames [{:class "java.lang.Thread" :method "sleep" :line nil}
                                                       {:class "shiftlefter.denials.executor$run_session" :method "invoke" :line 123}]}}))
        "R1: the first ShiftLefter frame beside the message")))

(deftest the-check-lines
  (is (str/includes? text "    Admin            guest    :denied/redirect  refused :denied/redirect at 0.2 s, settled 0.7 s → match"))
  (is (str/includes? text "    Login            guest    :allowed          let in (landmark) at 0.0 s, settled 0.5 s → match"))
  (is (str/includes? text "    Nav.admin-link   guest    :denied/absent    absent (on Login, watched 0.5 s after settle) → match (corroborated by admin)")
      "an absence vouched for by a shown check says who saw it (sl-ilq3)")
  (is (str/includes? text "    Side.admin-link  guest    :denied/absent    absent (on Login, watched 0.5 s after settle) → match (not corroborated)"))
  (is (str/includes? text "    Nav.admin-link   admin    :present          present (on Admin, visible after 0.0 s) → match"))
  (is (str/includes? text "    Reports          guest    :denied/redirect  unclassified after 3.0 s → UNCLASSIFIED"))
  (is (str/includes? text "    Admin            member   :denied/forbidden let in (landmark) at 0.1 s, settled 0.6 s → ESCALATION (never seen logged in)")
      "a failing result keeps its verdict and carries the caveat")
  (is (str/includes? text "    Login            member   :denied/cancelled refused :denied/cancelled at 0.0 s, settled 0.5 s → match · VACUOUS (never seen logged in)"))
  (is (str/includes? text "→ match  [proves first]"))
  (is (str/includes? text "→ match  [proves last, again]")))

(deftest the-slice-two-words
  ;; sl-tf6n: the disabled control (S16), the S22 label, the S21 sentence, the fn login
  (testing "a disabled control: a refusal's word, and a shown check's 'shown, disabled' (pin P1)"
    (is (= "disabled (on Members, rendered at 0.0 s, watched 0.5 s after settle)"
           (view/seen-text (check "Members" :user :refusal :denied/disabled
                                  {:outcome :named :answer :disabled :on-page "Members" :visible-after-ms 0 :window-ms 500} :match))))
    (is (= "shown, disabled (on Editor, rendered at 0.2 s, looked 3.0 s)"
           (view/seen-text (check "Editor" :member :shown :present
                                  {:outcome :named :answer :disabled :on-page "Editor" :visible-after-ms 200 :window-ms 3000} :match)))))
  (testing "S22: the ruled label, verbatim, after the verdict and its marks"
    (is (= "match (only the refusal was seen: no user type is let in here)"
           (view/verdict-text {:verdict :match :nobody-let-in true})))
    (is (= "only the refusal was seen: no user type is let in here" view/nobody-let-in-text)))
  (testing "a vacuous entry in words: the S21 bracket, the control nobody saw enabled"
    (is (= "session lost during the run — somewhere after Members [proved] and before Members [failed]; checked since: Admin, Reports, Nav.admin"
           (view/vacuity-entry-text {:reason :session-lost :proved-at "Members" :failed-at "Members" :since ["Admin" "Reports" "Nav.admin"]})))
    (is (= "session lost during the run — somewhere after Members [proved] and before Members [failed]; checked since: nothing"
           (view/vacuity-entry-text {:reason :session-lost :proved-at "Members" :failed-at "Members" :since []})))
    (is (= "session lost during the run" (view/vacuity-entry-text {:reason :session-lost})) "an entry without the bracket (hand-built) reads as before")
    (is (= "no allowed user saw Members.invite enabled"
           (view/vacuity-entry-text {:reason :nobody-saw-it-enabled :control "Members.invite"})))
    (is (= "never seen logged in" (view/vacuity-entry-text {:reason :never-seen-logged-in}))))
  (testing "a session logged in by a project function"
    (is (= "logged in by fn setup/token-login (0.3 s)"
           (view/login-result-text {:status :provisioned :login {:kind :fn :recipe "setup/token-login" :ms 300}})))))

(deftest a-flash-is-said-as-what-was-seen
  ;; sl-3z0k (Tower's wording, 11-20 19:41): two sightings, never a duration
  (let [preview (check "Preview" :guest :denial :denied/redirect
                       {:outcome :named :answer :denied/redirect :first-seen-ms 400 :settled-ms 900
                        :flash {:landmark-seen-at 0 :refusal-first-seen-at 400}} :match)]
    (is (record/valid? (assoc section :checks [preview])) (record/explain (assoc section :checks [preview])))
    (is (= (str "refused :denied/redirect at 0.4 s, settled 0.9 s; the page's landmark was showing to guest at 0.0 s;"
                " the refusal was first seen at 0.4 s")
           (view/seen-text preview)))
    (is (= "match" (view/verdict-text preview)) "never a failure: the verdict is unchanged"))
  (testing "no sighting, no claim"
    (is (= "refused :denied/redirect at 0.2 s, settled 0.7 s"
           (view/seen-text (check "Admin" :guest :denial :denied/redirect
                                  {:outcome :named :answer :denied/redirect :first-seen-ms 210 :settled-ms 710} :match)))))
  (testing "the bounds say the matrix does not check for flashes, before the scope line"
    (is (str/includes? text (str "    " (:flash-sentence bounds))))
    (is (< (index-of (str "    " (:flash-sentence bounds))) (index-of (str "    " (:scope bounds)))))))

(deftest the-two-unclassified-shapes
  (is (str/includes? text "    Reports · guest — matched nothing declared; the browser was at http://h/error, no declared landmark visible"))
  (is (str/includes? text "    Dashboard · member — never settled: Dashboard at 0.2 s, :denied/redirect at 0.9 s")))

(deftest the-headline-ratio-keeps-controls-apart
  (is (str/includes? text "  summary: page denials demonstrated: 1 of 3; 1 vacuous (member: never seen logged in) · control denials demonstrated: 1 of 2; 1 absent, not corroborated (no user was shown Side.admin-link) · allowed: 2 of 3 let in; controls shown: 1 of 1"))
  (testing "sl-tf6n: the last lines are labelled for what they list — what FAILED, what was NOT MEASURED, the settle time"
    (is (str/includes? text "  failed: escalation 0 · broken entitlement 0 · class mismatch 0 · unclassified 2 · logins failed 1\n"))
    (is (str/includes? text "  not measured: unobserved 0 · logins unobserved 0 · aborted 0 · unprovisionable 2\n"))
    (is (str/includes? text "  settle: 500 ms · a refused control is watched 5.0 s after its page settles"))
    (is (not (str/includes? text "failures:")) "the old label, which listed what was merely not measured, is gone"))
  (testing "an aborted session is on the not-measured line"
    (is (str/ends-with? (view/not-measured-line (assoc result :aborted 1))
                        "· aborted 1 · unprovisionable 2")))
  (testing "a dead app (sl-c809): unobserved counted apart in both ratios and beside the logins"
    (is (str/includes? (view/headline (assoc result
                                             :vacuous-by []
                                             :page-denials {:of 3 :demonstrated 0 :vacuous 0 :unobserved 3}
                                             :control-denials {:of 2 :demonstrated 0 :not-corroborated 0 :present 0 :not-reached 0 :vacuous 0 :unobserved 2})
                                      [:web])
                       "page denials demonstrated: 0 of 3; 0 vacuous; 3 unobserved · control denials demonstrated: 0 of 2; 2 unobserved · allowed"))
    (let [r (assoc result :logins-unobserved 1)]
      (is (str/ends-with? (view/failed-line r) "· logins failed 0") "a login the app never answered did not FAIL…")
      (is (str/includes? (view/not-measured-line r) "· logins unobserved 1 ·") "…it was not measured"))))

(deftest the-summary-names-why-an-absence-did-not-count
  (testing "a control that appeared for its user later than the absence looked (pin P4)"
    (is (str/includes?
         (view/headline (assoc result
                               :control-denials {:of 2 :demonstrated 0 :not-corroborated 2 :present 0 :not-reached 0 :vacuous 0}
                               :not-corroborated-by [{:element "Side.admin-link" :interface :web :reason :nobody-shown :text nil}
                                                     {:element "Nav.admin-link" :interface :web :reason :late
                                                      :text "looked until 0.5 s after the page settled; the control appeared 1.4 s after it for admin"}])
                        [:web])
         "control denials demonstrated: 0 of 2; 2 absent, not corroborated (no user was shown Side.admin-link; Nav.admin-link: looked until 0.5 s after the page settled; the control appeared 1.4 s after it for admin)")))
  (testing "sl-p2ou: the evidence ratios name what did not run beside the plan's denominator"
    (let [l (view/headline (assoc result :allowed {:of 7 :let-in 4 :not-run 3}
                                  :controls-shown {:of 2 :shown 0 :not-run 2})
                           [:web])]
      (is (str/ends-with? l "allowed: 4 of 7 let in; 3 not run; controls shown: 0 of 2; 2 not run"))))
  (testing "sl-p2ou: shown checks in the plan, none run — the ratio still prints"
    (is (str/includes? (view/headline (assoc result :controls-shown {:of 1 :shown 0 :not-run 1}) [:web])
                       "controls shown: 0 of 1; 1 not run")))
  (testing "no shown checks in the plan: the shown ratio is not printed"
    (let [l (view/headline (assoc result :controls-shown {:of 0 :shown 0}) [:web])]
      (is (not (str/includes? l "controls shown")))
      (is (str/ends-with? l "allowed: 2 of 3 let in")))))

(deftest the-classic-header-and-the-records-that-ran-nothing
  (is (= "derived denials (run):" (view/header nil)))
  (testing "not run (pin P3b): the record's own sentence"
    (is (= ["derived denials (run, inside setup group \"g\"):"
            "  NOT RUN: setup group \"g\" never reached its scenarios (its :start or planning failed) — nothing demonstrated, nothing counted"]
           (view/lines (record/not-run "g" :group-planning-failed)))))
  (testing "skipped by the filter: one line"
    (is (= ["derived denials: matrix skipped by filter (--skip-denials)"]
           (view/lines (record/skipped "g")))))
  (testing "aborted outside any session: the header, the bounds, one sentence"
    (let [ls (view/lines {:status :aborted :group "g" :bounds bounds :reason :exception
                          :text "the matrix threw before any result was recorded: java.lang.IllegalStateException: boom"})]
      (is (= "derived denials (run, inside setup group \"g\"):" (first ls)))
      (is (= "  bounds:" (second ls)))
      (is (= "  ABORTED (degrades the run, exit 4): the matrix threw before any result was recorded: java.lang.IllegalStateException: boom"
             (last ls))))))

(deftest no-unclassified-no-section
  (testing "a run with every visit named prints no unclassified section"
    (let [r (update section :checks #(vec (remove (fn [c] (= :unclassified (get-in c [:seen :outcome]))) %)))]
      (is (not-any? #(= "  unclassified:" %) (view/lines r))))))

(deftest a-namespaced-subject-type-keeps-its-namespace-on-the-console
  ;; sl-nh14: :shop/admin and :blog/admin never both read "admin"
  (let [s (-> section
              (assoc :sessions [{:subject :shop/admin :interface :web :auth :none :status :provisioned :login {:kind :anonymous :ms 1}}
                                {:subject :blog/admin :interface :web :auth :none :status :provisioned :login {:kind :anonymous :ms 1}}])
              (assoc :checks [(check "Admin" :shop/admin :denial :denied/redirect
                                     {:outcome :named :answer :denied/redirect :first-seen-ms 0 :settled-ms 500} :match)
                              (check "Admin" :blog/admin :denial :denied/redirect
                                     {:outcome :named :answer :let-in :grade :landmark :first-seen-ms 0 :settled-ms 500} :escalation)]))
        t (str/join "\n" (view/lines s))]
    (is (re-find #"(?m)^\s+shop/admin\s+web\s" t) t)
    (is (re-find #"(?m)^\s+blog/admin\s+web\s" t) t)
    (is (re-find #"Admin\s+shop/admin\s" t))
    (is (re-find #"Admin\s+blog/admin\s.*ESCALATION" t))))
