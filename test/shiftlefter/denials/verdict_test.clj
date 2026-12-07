(ns shiftlefter.denials.verdict-test
  "sl-5ns1 — the verdict table (R5), the vacuity rows (S6), the summary with
   page denials and control checks apart (pin P4) and the exit code (S7, S13,
   R10, call C5)."
  (:require [clojure.test :refer [deftest is testing]]
            [shiftlefter.denials.verdict :as verdict]))

(defn- direct [expected] {:check (if (= :allowed expected) :allowed :denial) :expected expected
                          :cell {:region "Editor" :subject :visitor :interface :web}})
(defn- control [] {:check :presence :expected :denied/absent
                   :cell {:region "Nav" :element "Nav.newArticle" :subject :visitor :interface :web}})
(defn- shown [] {:check :presence :expected :present
                 :cell {:region "Nav" :element "Nav.newArticle" :subject :member :interface :web}})
(defn- named [a] {:outcome :named :answer a})

(deftest the-r5-table
  ;; sl-cyg0: the judge compares answers to the words :let-in, :present,
  ;; :absent, :disabled and :allowed, so no class may be named one of them —
  ;; the LOADER refuses it (expectations_test
  ;; the-matrix-answer-words-are-reserved-class-names); the judge needs no guard.
  (testing "allowed"
    (is (= :match (verdict/judge (direct :allowed) (named :let-in))))
    (is (= :broken-entitlement (verdict/judge (direct :allowed) (named :denied/redirect))))
    (is (= :unclassified (verdict/judge (direct :allowed) {:outcome :unclassified}))))
  (testing "a denial class"
    (is (= :match (verdict/judge (direct :denied/redirect) (named :denied/redirect))))
    (is (= :class-mismatch (verdict/judge (direct :denied/redirect) (named :denied/cancelled))))
    (is (= :escalation (verdict/judge (direct :denied/redirect) (named :let-in))))
    (is (= :unclassified (verdict/judge (direct :denied/redirect) {:outcome :unclassified}))))
  (testing "a declared SET of acceptable classes is the tolerance (R5)"
    (is (= :match (verdict/judge (direct #{:denied/redirect :denied/cancelled}) (named :denied/cancelled))))
    (is (= :class-mismatch (verdict/judge (direct #{:denied/redirect :denied/cancelled}) (named :denied/forbidden)))))
  (testing "controls"
    (is (= :match (verdict/judge (control) (named :absent))))
    (is (= :escalation (verdict/judge (control) (named :present))))
    (is (= :not-reached (verdict/judge (control) {:outcome :not-reached})))
    (is (= :unclassified (verdict/judge (control) {:outcome :unclassified}))))
  (testing "a SHOWN check (S18, sl-ilq3): the listed type must see the control"
    (is (= :match (verdict/judge (shown) (named :present))))
    (is (= :broken-entitlement (verdict/judge (shown) (named :absent))))
    (is (= :not-reached (verdict/judge (shown) {:outcome :not-reached}))))
  (testing "the browser died mid-visit"
    (is (= :unobserved (verdict/judge (direct :allowed) {:outcome :unobserved})))))

(deftest the-disabled-control-rows-of-the-table
  ;; S16 (sl-tf6n) with Tower's pins P1 and C3
  (let [accepts {:denied/absent #{:absent} :denied/disabled #{:disabled}}
        refusal (fn [expected] (assoc (control) :expected expected))]
    (testing "a SHOWN check seen disabled is a match (pin P1: a Save button on an empty form); absent stays a broken entitlement"
      (is (= :match (verdict/judge (shown) (named :disabled) accepts)))
      (is (= :broken-entitlement (verdict/judge (shown) (named :absent) accepts))))
    (testing "a refusal: present is an escalation whatever the class"
      (is (= :escalation (verdict/judge (refusal :denied/disabled) (named :present) accepts)))
      (is (= :escalation (verdict/judge (refusal :denied/absent) (named :present) accepts))))
    (testing "the class says which answer it accepts; the other is refused the wrong way"
      (is (= :match (verdict/judge (refusal :denied/disabled) (named :disabled) accepts)))
      (is (= :class-mismatch (verdict/judge (refusal :denied/disabled) (named :absent) accepts)))
      (is (= :match (verdict/judge (refusal :denied/absent) (named :absent) accepts)))
      (is (= :class-mismatch (verdict/judge (refusal :denied/absent) (named :disabled) accepts))))
    (testing "a set of classes accepts the union"
      (is (= :match (verdict/judge (refusal #{:denied/absent :denied/disabled}) (named :disabled) accepts)))
      (is (= :match (verdict/judge (refusal #{:denied/absent :denied/disabled}) (named :absent) accepts))))
    (testing "no accepts map: the pre-S16 reading — a class stands for absence"
      (is (= :match (verdict/judge (refusal :denied/absent) (named :absent))))
      (is (= :class-mismatch (verdict/judge (refusal :denied/absent) (named :disabled)))))))

(deftest corroborate-wants-an-enabled-witness-for-a-disabled-match
  ;; pin P2: finding the control proves the locator, not that the disabling
  ;; is about who is looking
  (let [disabled (assoc (control) :expected :denied/disabled :verdict :match
                        :seen {:outcome :named :answer :disabled :window-ms 500})
        seen-enabled (assoc (shown) :verdict :match :seen {:outcome :named :answer :present :visible-after-ms 1400})
        seen-disabled (assoc (shown) :verdict :match :seen {:outcome :named :answer :disabled :visible-after-ms 0})]
    (testing "some allowed type saw it ENABLED, any time in the run → corroborated, the window not consulted"
      (let [[d] (verdict/corroborate [disabled seen-enabled])]
        (is (= {:by [:member]} (:corroborated d)))
        (is (nil? (:vacuous d)))))
    (testing "every allowed type saw it disabled too → vacuous, with the reason"
      (let [[d s] (verdict/corroborate [disabled seen-disabled])]
        (is (= :nobody-saw-it-enabled (:vacuous d)))
        (is (nil? (:corroborated d)))
        (is (nil? (:not-corroborated d)) "not the absence's mark")
        (is (= :match (:verdict s)) "the shown check that saw it disabled is still a match (pin P1)")))
    (testing "nobody shown at all → vacuous too"
      (is (= :nobody-saw-it-enabled (:vacuous (first (verdict/corroborate [disabled]))))))
    (testing "a result already vacuous keeps its reason"
      (is (= :session-lost (:vacuous (first (verdict/corroborate [(assoc disabled :vacuous :session-lost)]))))))
    (testing "an ABSENCE is vouched for by a sighting enabled or disabled: either proves the locator"
      (let [absent (assoc (control) :verdict :match :seen {:outcome :named :answer :absent :window-ms 500})
            [a] (verdict/corroborate [absent seen-disabled])]
        (is (= {:by [:member]} (:corroborated a)))))
    (testing "the summary: a corroborated disabled match is demonstrated; a vacuous one is counted vacuous"
      (let [s1 (verdict/summary (verdict/corroborate [disabled seen-enabled]) [{:status :provisioned}])
            s2 (verdict/summary (verdict/corroborate [disabled seen-disabled]) [{:status :provisioned}])]
        (is (= {:of 1 :demonstrated 1 :not-corroborated 0 :present 0 :not-reached 0 :vacuous 0 :unobserved 0 :not-run 0} (:control-denials s1)))
        (is (= {:of 1 :demonstrated 0 :not-corroborated 0 :present 0 :not-reached 0 :vacuous 1 :unobserved 0 :not-run 0} (:control-denials s2)))
        (is (= [{:subject :visitor :interface :web :reason :nobody-saw-it-enabled :control "Nav.newArticle"}] (:vacuous-by s2)))))))

(defn- results [& vs]
  (vec (for [[check proves verdict] vs]
         (-> (case check
               :allowed (direct :allowed)
               :denial (direct :denied/redirect)
               :control (control)
               :shown (shown))
             (assoc :proves proves :verdict verdict)))))

(def ^:private proof {:subject :member :interface :web :pages ["Editor"] :reason nil})

(deftest the-four-s6-rows
  (testing "let in first and last: the denials count"
    (is (nil? (verdict/vacuity-reason (results [:allowed :first :match] [:denial nil :match] [:allowed :last :match]) proof))))
  (testing "refused at the first proving page: never seen logged in"
    (is (= :never-seen-logged-in
           (verdict/vacuity-reason (results [:allowed :first :broken-entitlement] [:denial nil :match] [:allowed :last :match]) proof))))
  (testing "refused at the last: session lost"
    (is (= :session-lost
           (verdict/vacuity-reason (results [:allowed :first :match] [:denial nil :match] [:allowed :last :broken-entitlement]) proof))))
  (testing "a proof row with a :reason (no proving page) is a planning error upstream — nil here, never a vacuity"
    (is (nil? (verdict/vacuity-reason (results [:allowed nil :match] [:denial nil :match]) (assoc proof :reason :address-only)))))
  (testing "an anonymous session has no proof row and is never vacuous"
    (is (nil? (verdict/vacuity-reason (results [:denial nil :match]) nil)))))

(deftest apply-vacuity-stamps-matching-denials-and-controls-and-caveats-the-failing-ones
  (let [rs (verdict/apply-vacuity
            (results [:allowed :first :broken-entitlement] [:denial nil :match] [:control nil :match]
                     [:denial nil :escalation] [:control nil :unclassified] [:allowed :last :match])
            proof)]
    (is (= [nil :never-seen-logged-in :never-seen-logged-in nil nil nil] (mapv :vacuous rs))
        "only the matching denials and controls are vacuous; allowed checks never")
    (is (= [nil nil nil :never-seen-logged-in :never-seen-logged-in nil] (mapv :caveat rs))
        "a failing result keeps its verdict and carries the caveat (S13 as amended)")
    (is (= [:broken-entitlement :match :match :escalation :unclassified :match] (mapv :verdict rs)))))

(deftest a-shown-check-is-evidence-never-vacuous
  (let [rs (verdict/apply-vacuity
            (results [:allowed :first :broken-entitlement] [:shown nil :match] [:shown nil :broken-entitlement] [:allowed :last :match])
            proof)]
    (is (= [nil nil nil nil] (mapv :vacuous rs)) "a control that was SEEN stands, whatever the proving pages said")
    (is (= [nil nil :never-seen-logged-in nil] (mapv :caveat rs)) "an unshown one keeps its verdict with the caveat")))

(deftest the-summary-keeps-page-denials-and-controls-apart
  (let [rs (-> (results [:allowed :first :match] [:denial nil :match] [:denial nil :escalation]
                        [:control nil :match] [:control nil :not-reached] [:allowed :last :match])
               (conj (assoc (direct :allowed) :proves :last :revisit true :verdict :match)))
        s (verdict/summary rs [{:status :provisioned} {:status :unprovisionable}])]
    (is (= {:of 2 :demonstrated 1 :vacuous 0 :unobserved 0 :not-run 0} (:page-denials s)))
    (is (= {:of 2 :demonstrated 0 :not-corroborated 1 :present 0 :not-reached 1 :vacuous 0 :unobserved 0 :not-run 0} (:control-denials s))
        "controls are not in M (pin P4); an absence nobody vouched for is not demonstrated (pin P1)")
    (is (= [{:element "Nav.newArticle" :interface :web :reason :nobody-shown :text nil}] (:not-corroborated-by s)))
    (is (= {:of 0 :shown 0 :not-run 0} (:controls-shown s)))
    (is (= {:of 2 :let-in 2 :not-run 0} (:allowed s)) "the revisit is outside the allowed count (call C4)")
    (is (= 1 (get-in s [:failures :escalation])))
    (is (= 1 (:unprovisionable s)))
    (is (= 0 (:unprovisioned s)))))

(defn- absent-seen [window] {:outcome :named :answer :absent :window-ms window})
(defn- present-seen [after] {:outcome :named :answer :present :visible-after-ms after :window-ms 3000})

(deftest corroborate-vouches-for-an-absence-with-a-shown-check-of-the-same-control
  (let [absent (assoc (control) :verdict :match :seen (absent-seen 500))
        seen-by-member (assoc (shown) :verdict :match :seen (present-seen 0))]
    (testing "the same control, the same instance, seen within the window → corroborated by the type"
      (let [[a m] (verdict/corroborate [absent seen-by-member])]
        (is (= {:by [:member]} (:corroborated a)))
        (is (nil? (:not-corroborated a)))
        (is (= seen-by-member m) "the shown check passes through untouched")))
    (testing "nobody was shown it"
      (is (= {:reason :nobody-shown} (:not-corroborated (first (verdict/corroborate [absent]))))))
    (testing "another control, or another instance, vouches for nothing"
      (let [other (assoc-in seen-by-member [:cell :element] "Nav.settings")
            elsewhere (assoc-in seen-by-member [:cell :interface] :web-tor)]
        (is (= {:reason :nobody-shown} (:not-corroborated (first (verdict/corroborate [absent other elsewhere])))))))
    (testing "an unshown (failed) shown check vouches for nothing"
      (is (= {:reason :nobody-shown}
             (:not-corroborated (first (verdict/corroborate [absent (assoc seen-by-member :verdict :broken-entitlement)]))))))
    (testing "pin P4: seen later than the absence looked → not corroborated, and the line says why"
      (let [late (assoc (shown) :verdict :match :seen (present-seen 1400))
            [a] (verdict/corroborate [absent late])]
        (is (= :late (get-in a [:not-corroborated :reason])))
        (is (= "looked until 0.5 s after the page settled; the control appeared 1.4 s after it for member" (get-in a [:not-corroborated :text])))
        (is (nil? (:corroborated a)))))
    (testing "one sighting in time is enough; the late one does not spoil it"
      (let [late (assoc (shown) :verdict :match :seen (present-seen 1400))
            [a] (verdict/corroborate [absent late seen-by-member])]
        (is (= {:by [:member]} (:corroborated a)))))
    (testing "a vacuous session's sighting still vouches: the locator found something"
      (let [[a] (verdict/corroborate [absent (assoc seen-by-member :vacuous :session-lost)])]
        (is (= {:by [:member]} (:corroborated a)))))
    (testing "only the demonstrated count moves: an escalation (present) is not an absence to vouch for"
      (let [present (assoc (control) :verdict :escalation :seen {:outcome :named :answer :present})
            [p] (verdict/corroborate [present seen-by-member])]
        (is (nil? (:corroborated p)))
        (is (nil? (:not-corroborated p)))))
    (testing "the summary counts corroborated absences as demonstrated and nothing else (pin P1)"
      (let [rs (verdict/corroborate [absent (assoc-in absent [:cell :element] "Nav.settings") seen-by-member])
            s (verdict/summary rs [{:status :provisioned}])]
        (is (= {:of 2 :demonstrated 1 :not-corroborated 1 :present 0 :not-reached 0 :vacuous 0 :unobserved 0 :not-run 0} (:control-denials s)))
        (is (= [{:element "Nav.settings" :interface :web :reason :nobody-shown :text nil}] (:not-corroborated-by s)))
        (is (= {:of 1 :shown 1 :not-run 0} (:controls-shown s)))
        (is (= 0 (verdict/exit-code rs [{:status :provisioned}])) "not corroborated is never a failure")))))

(deftest an-unproven-session-counts-no-match-but-keeps-every-failure
  (let [rs (verdict/apply-vacuity
            (results [:allowed :first :broken-entitlement] [:denial nil :match] [:denial nil :escalation])
            proof)
        s (verdict/summary rs [{:status :provisioned}])]
    (is (= {:of 2 :demonstrated 0 :vacuous 1 :unobserved 0 :not-run 0} (:page-denials s)) "the match is vacuous, the escalation is not")
    (is (= 1 (get-in s [:failures :escalation])) "an escalation after a failed login is still a finding")
    (is (= [{:subject :visitor :interface :web :reason :never-seen-logged-in}] (:vacuous-by s)))
    (is (= 1 (verdict/exit-code rs [{:status :provisioned}])))))

(deftest the-exit-code
  (testing "all matching → 0"
    (is (= 0 (verdict/exit-code (results [:allowed :first :match] [:denial nil :match]) [{:status :provisioned}]))))
  (testing "a failing verdict → 1"
    (is (= 1 (verdict/exit-code (results [:denial nil :escalation]) [])))
    (is (= 1 (verdict/exit-code (results [:denial nil :class-mismatch]) [])))
    (is (= 1 (verdict/exit-code (results [:allowed nil :broken-entitlement]) [])))
    (is (= 1 (verdict/exit-code (results [:shown nil :broken-entitlement]) [])) "a control not shown to its user")
    (is (= 1 (verdict/exit-code (results [:denial nil :unclassified]) []))))
  (testing "a declared login that failed → 1 (S7)"
    (is (= 1 (verdict/exit-code [] [{:status :unprovisioned}]))))
  (testing "unprovisionable alone is a count → 0 (R10)"
    (is (= 0 (verdict/exit-code [] [{:status :unprovisionable}]))))
  (testing "a failing result is never relabelled vacuous: after a failed opener it keeps its verdict and the run is red (S13 as amended)"
    (let [rs (verdict/apply-vacuity (results [:allowed :first :broken-entitlement] [:denial nil :escalation] [:denial nil :match]) proof)]
      (is (= [nil :never-seen-logged-in nil] (mapv :caveat rs)))
      (is (= [nil nil :never-seen-logged-in] (mapv :vacuous rs)))
      (is (= 1 (verdict/exit-code rs [{:status :provisioned}])))))
  (testing "vacuous matches alone never move the exit code; no floor"
    (is (= 0 (verdict/exit-code (mapv #(assoc % :vacuous :session-lost) (results [:denial nil :match] [:control nil :match])) []))
        "zero of two demonstrated is still exit 0"))
  (testing "not reached is not a failure"
    (is (= 0 (verdict/exit-code (results [:control nil :not-reached]) []))))
  (testing "an unobserved visit → 4, over everything"
    (is (= 4 (verdict/exit-code (results [:allowed nil :unobserved] [:denial nil :escalation]) [{:status :unprovisioned}]))))
  (testing "a session the executor's throw ended → 4 (sl-beaw pin P1): the measurement was never made"
    (is (= 4 (verdict/exit-code (results [:denial nil :match]) [{:status :aborted}])))
    (is (= 4 (verdict/exit-code (results [:denial nil :escalation]) [{:status :aborted}])) "over a failing verdict too")
    (is (= 1 (:aborted (verdict/summary [] [{:status :aborted} {:status :provisioned}]))))))

(deftest a-login-the-app-never-answered-is-unobserved-not-a-failed-login
  ;; sl-c809 pin P2
  (let [dead {:status :unprovisioned :unprovisioned {:kind :macro :recipe "r" :step "s" :error "SUT unreachable" :class :observation}}
        wrong {:status :unprovisioned :unprovisioned {:kind :macro :recipe "r" :step "s" :error "timed out" :class :assertion}}
        plain {:status :unprovisioned :unprovisioned {:kind :macro :recipe "r" :error "did not bind"}}]
    (is (verdict/unobserved-login? dead))
    (is (not (verdict/unobserved-login? wrong)))
    (is (not (verdict/unobserved-login? plain)))
    (is (= 4 (verdict/exit-code [] [dead])))
    (is (= 1 (verdict/exit-code [] [wrong])))
    (is (= 1 (verdict/exit-code [] [plain])))
    (is (= 4 (verdict/exit-code (results [:denial nil :escalation]) [dead])) "4 over a failing verdict, like an unobserved visit")
    (let [s (verdict/summary (results [:denial nil :unobserved] [:control nil :unobserved] [:denial nil :match]) [dead wrong])]
      (is (= 2 (:unprovisioned s)))
      (is (= 1 (:logins-unobserved s)))
      (is (= 1 (get-in s [:page-denials :unobserved])) "counted apart (R11)")
      (is (= 1 (get-in s [:control-denials :unobserved])))
      (is (= 1 (get-in s [:page-denials :demonstrated]))))))

(deftest stamp-vacuous-with-a-given-reason
  ;; the abort path's stamp: matches vacuous, failures caveated, evidence untouched
  (let [rs (verdict/stamp-vacuous (results [:allowed :first :match] [:denial nil :match] [:control nil :match]
                                           [:shown nil :match] [:denial nil :escalation])
                                  :session-aborted)]
    (is (= [nil :session-aborted :session-aborted nil nil] (mapv :vacuous rs)))
    (is (= [nil nil nil nil :session-aborted] (mapv :caveat rs)))
    (is (= "session aborted before its proof closed" (verdict/vacuity-text :session-aborted)))))

(deftest the-summary-takes-the-plans-denominators-and-names-what-never-ran
  ;; sl-tf6n, call C9
  (let [rs (results [:denial nil :match] [:control nil :match])
        s (verdict/summary rs [{:status :provisioned} {:status :unprovisioned}] {:denials 4 :controls 3})]
    (is (= {:of 4 :demonstrated 1 :vacuous 0 :unobserved 0 :not-run 3} (:page-denials s)))
    (is (= 3 (get-in s [:control-denials :of])))
    (is (= 2 (get-in s [:control-denials :not-run])))
    (is (= 0 (get-in (verdict/summary rs [{:status :provisioned}] {:denials 1 :controls 1}) [:page-denials :not-run])))))

(deftest a-lost-session-says-where-and-what-was-checked-since
  ;; S21 (sl-tf6n, call C6): the entry carries the bracket and the checks
  ;; made between the proof and the failed closer, in order
  (let [editor (fn [proves verdict] (assoc (direct :allowed) :proves proves :verdict verdict
                                           :cell {:region "Editor" :subject :visitor :interface :web}))
        at (fn [region verdict] (assoc (direct :denied/redirect) :verdict verdict
                                       :cell {:region region :subject :visitor :interface :web}))
        rs (verdict/apply-vacuity
            [(editor :first :match)
             (at "Settings" :match)
             (assoc (control) :verdict :match :seen {:outcome :named :answer :absent})
             (at "Admin" :match)
             (editor :last :broken-entitlement)]
            proof)
        s (verdict/summary rs [{:status :provisioned}])]
    (is (= [{:subject :visitor :interface :web :reason :session-lost
             :proved-at "Editor" :failed-at "Editor" :since ["Settings" "Nav.newArticle" "Admin"]}]
           (:vacuous-by s)))))

(deftest unprovisionable-counts-types-as-the-dry-run-does
  ;; sl-lmdi (b): a costume type on two instances is one type this release
  ;; cannot run — the run's count and the plan's mean the same thing
  (let [sessions [{:subject :member :interface :web :status :unprovisionable :unprovisionable {:kind :costume}}
                  {:subject :member :interface :web-tor :status :unprovisionable :unprovisionable {:kind :costume}}
                  {:subject :bot :interface nil :status :unprovisionable :unprovisionable {:kind :no-session}}
                  {:subject :guest :interface :web :status :provisioned}]]
    (is (= 2 (:unprovisionable (verdict/summary [] sessions))))))
