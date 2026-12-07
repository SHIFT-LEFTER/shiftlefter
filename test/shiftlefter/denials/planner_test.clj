(ns shiftlefter.denials.planner-test
  "sl-lqhv acceptance re-based on the declared allowed set (sl-xl0c) and
   given the declaration changes of sl-snuc (G0 — fixtures only; the claim
   is 'enumerates correctly'): the pure planner over the fixture glossaries
   and expectations file, never a scenario. The exact check set; every pair
   of a mentioned page enumerated (S2); the unmeasured page (S1); `#{}`;
   `:any` over an unprovisionable type; allowed and denial checks of one
   record shape; the keyed session and the costume layer (S9/S10); the
   recognition grade per door (S11, pin 1); the proving pages, the bracket
   order and the closing revisit (S6); the two 'cannot prove' reasons
   (pin 2); the default-inheritance property; adding a subject type grows
   the plan by one denial per page and leaves :exception-cells alone (E1);
   two loads print byte-identical plans and a ten-page :allowed keeps the
   author's order."
  (:require [babashka.fs :as fs]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [clojure.test.check :as tc]
            [clojure.test.check.generators :as gen]
            [clojure.test.check.properties :as prop]
            [shiftlefter.denials.expectations :as x]
            [shiftlefter.denials.plan-view :as plan-view]
            [shiftlefter.denials.planner :as planner]
            [shiftlefter.denials.verdict :as verdict]
            [shiftlefter.intent.loader :as loader]
            [shiftlefter.svo.glossary :as glossary]))

(def ^:private root "test/fixtures/denials-project/sl/")

(def ^:private fixture-glossary
  (delay (:ok (glossary/load-all-glossaries-strict
               {:subjects (str root "glossary/subjects.edn")
                :intents (str root "glossary/intents")}))))

(def ^:private fixture-intents
  (delay (:ok (loader/load-all-intents (str root "glossary/intents")))))

(defn- read-fixture-expectations []
  (:ok (x/read-file (str root "expectations.edn"))))

(def ^:private fixture-expectations (delay (read-fixture-expectations)))

(def ^:private interfaces {:web {:type :web :adapter :etaoin}})
(def ^:private costumes {:member {:interface :web}})

(defn- fixture-plan [& {:as overrides}]
  (planner/plan (merge {:glossary @fixture-glossary
                        :intents @fixture-intents
                        :interfaces interfaces
                        :costumes costumes
                        :expectations @fixture-expectations
                        :circumstance nil
                        :relativize #(subs % (count root))}
                       overrides)))

(defn- with-allowed
  "The fixture expectations with `:allowed` entries added (the index then
   no longer vouches for the page order — the map's own order is used)."
  [exp m]
  (-> exp (update-in [:data :allowed] merge m) (assoc :indexed nil :content nil)))

(defn- with-rows [exp & rows]
  (-> exp (update-in [:data :cells] into rows) (assoc :indexed nil :content nil)))

(defn- with-subjects
  "The fixture glossary with subject entries replaced/added (def-sites
   untouched: a type the index cannot place sorts after the placed ones)."
  [g m]
  (update g :subjects merge m))

(defn- counted [plan] (remove :revisit (:cells plan)))

(defn- identities [plan]
  (set (map (fn [{:keys [cell expected]}]
              [(or (:element cell) (:region cell)) (:subject cell) (:door cell) expected])
            (counted plan))))

(defn- checks-at [plan region]
  (filter #(= region (get-in % [:cell :region])) (:cells plan)))

(defn- order [plan]
  (mapv (fn [c] [(or (get-in c [:cell :element]) (get-in c [:cell :region]))
                 (get-in c [:cell :subject]) (:proves c) (boolean (:revisit c))])
        (:cells plan)))

(defn- of-subject [plan t] (filter #(= t (get-in % [:cell :subject])) (:cells plan)))

;; -----------------------------------------------------------------------------
;; The exact check set
;; -----------------------------------------------------------------------------

(deftest fixture-enumerates-exactly
  (let [plan (fixture-plan)]
    (is (= #{["Admin" :guest :direct :denied/redirect]
             ["Admin" :member :direct :denied/forbidden]
             ["Admin" :admin :direct :allowed]
             ["Admin" :bot :direct :denied/redirect]
             ["Dashboard" :guest :direct :denied/redirect]
             ["Dashboard" :member :direct :allowed]
             ["Dashboard" :admin :direct :allowed]
             ["Dashboard" :bot :direct :denied/redirect]
             ["Login" :guest :direct :allowed]
             ["Login" :member :direct :allowed]
             ["Login" :admin :direct :allowed]
             ["Login" :bot :direct :allowed]
             ;; the control line (S18): shown to member and admin, refused to the rest
             ["Nav.admin-link" :guest :presence :denied/absent]
             ["Nav.admin-link" :member :presence :present]
             ["Nav.admin-link" :admin :presence :present]
             ["Nav.admin-link" :bot :presence :denied/absent]
             ;; the hand-written row
             ["Nav.dashboard-link" :guest :presence :denied/absent]}
           (identities plan)))
    (is (= {:cells 17 :allowed-checks 7 :denial-checks 5 :element-checks 5 :control-shown-checks 2 :exception-cells 2
            :unmeasured 1 :not-checked 0 :underivable-no-instance 1 :unprovisionable 2
            :address-only-pages 0}
           (:summary plan))
        "exception rows: member@Admin by subject default and the hand-written row; the control line is policy")
    (is (= 18 (count (:cells plan))) "seventeen checks and the member's closing revisit")
    (is (= [] (:errors plan)) "every type with a login has a proving page")
    (testing "every check carries the nil object slot and the interface instance (R1)"
      (is (every? #(and (contains? (:cell %) :object) (nil? (:object (:cell %)))
                        (= :web (:interface (:cell %))))
                  (:cells plan))))
    (testing "session order (S6): types as the glossary declares them; the member's and admin's brackets; everyone else in file order"
      (is (= [["Admin" :guest nil false] ["Dashboard" :guest nil false] ["Login" :guest nil false] ["Nav.admin-link" :guest nil false] ["Nav.dashboard-link" :guest nil false]
              ["Dashboard" :member :first false] ["Admin" :member nil false] ["Nav.admin-link" :member nil false] ["Login" :member nil false] ["Dashboard" :member :last true]
              ["Admin" :admin :first false] ["Nav.admin-link" :admin nil false] ["Login" :admin nil false] ["Dashboard" :admin :last false]
              ["Admin" :bot nil false] ["Dashboard" :bot nil false] ["Login" :bot nil false] ["Nav.admin-link" :bot nil false]]
             (order plan))))
    (testing "the planner never saw a scenario: Reports is unmeasured, not owned by anybody's steps"
      (is (empty? (checks-at plan "Reports"))))))

(deftest allowed-and-denial-checks-share-one-record-shape
  (let [plan (fixture-plan)
        allowed (first (filter #(and (= :allowed (:check %)) (= "Admin" (get-in % [:cell :region]))) (:cells plan)))
        denial (first (filter #(= :denial (:check %)) (:cells plan)))]
    (is (= (set (keys allowed)) (set (keys denial))) "stage 2 treats them alike")
    (is (= (set (keys (:cell allowed))) (set (keys (:cell denial)))))
    (is (= :allowed (:expected allowed)))
    (is (= :allowed (:expected-from allowed)))
    (is (= 19 (:expected-at allowed)) "the :allowed entry's line")
    (is (= {:path "/admin"} (:door allowed)))
    (is (contains? allowed :recognition))
    (is (contains? allowed :proves))))

(deftest bounds-lead-with-what-is-not-measured
  (let [{:keys [bounds]} (fixture-plan)]
    (is (= ["Forbidden" "Nav"] (:regions-no-door bounds)))
    (is (= ["Reports"] (:unmeasured bounds)) "a door :allowed never mentions (S1)")
    (is (= [] (:no-allowed-type bounds)))
    (is (= ["Article"] (:underivable-no-instance bounds)) "the only door is parametric")
    (is (= [:member :bot] (:unprovisionable bounds))
        "sl-lmdi (b): the member logs in by costume, which this release cannot run — a gap, named with the bot")
    (is (= [] (:address-only bounds)) "every fixture page has a landmark since S13 was amended")
    (is (not (contains? bounds :no-proving-page-line)) "no 'will be vacuous' line: a type without proof is an error, not a bound")
    (is (= planner/interface-sentence (:interface-sentence bounds)))
    (is (= planner/object-sentence (:object-sentence bounds)))
    (is (= planner/flash-sentence (:flash-sentence bounds)) "sl-3z0k: the matrix does not check for flashes")
    (is (= planner/scope-sentence (:scope bounds)) "the S25 scope line, verbatim (sl-c809)")
    (is (str/starts-with? planner/scope-sentence "Page and control level. It shows what the page offers each user, not what the server would do if asked."))
    (is (not (contains? bounds :selection)) "no suite, no selection to describe")))

(deftest subject-types-in-declared-order
  (is (= [:guest :member :admin :bot] (planner/subject-types @fixture-glossary))
      "the subjects file's order, not alphabetical"))

;; -----------------------------------------------------------------------------
;; Sessions (S9, S10)
;; -----------------------------------------------------------------------------

(deftest sessions-keyed-by-interface
  (is (= {:admin {:web {:auth {:macro "admin logs in"}}}
          :bot :unprovisionable
          :guest {:web {:auth :none}}
          :member {:web {:auth :costume :wears :member}}}
         (planner/subject-sessions @fixture-glossary interfaces costumes)))
  (testing "a type key resolves to the type's default instance; an instance key to itself"
    (let [two {:web {:type :web} :web-tor {:type :web}}]
      (is (= {:a {:web {:auth :none}} :b {:web-tor {:auth :none}}}
             (planner/subject-sessions {:subjects {:a {:session {:web {:auth :none}}}
                                                   :b {:session {:web-tor {:auth :none}}}}}
                                       two {})))
      (is (= {:a :unprovisionable}
             (planner/subject-sessions {:subjects {:a {:session {:web {:auth :none}}}}}
                                       {:web-a {:type :web} :web-b {:type :web}} {}))
          "an ambiguous type key resolves to nothing (the validator names it)")))
  (testing "the costume is a layer (S9)"
    (is (= {:a :unprovisionable}
           (planner/subject-sessions {:subjects {:a {:wears :a}}} interfaces {}))
        ":wears alone is no login")
    (is (= {:a {:web {:auth {:macro "m"} :wears :a}}}
           (planner/subject-sessions {:subjects {:a {:wears :a :session {:web {:auth {:macro "m"}}}}}} interfaces {}))
        "start from the profile, then run the recipe")
    (is (= {:a {:web {:auth {:macro "m"}} :web-tor {:auth :costume :wears :a}}}
           (planner/subject-sessions {:subjects {:a {:wears :a :session {:web {:auth {:macro "m"}}
                                                                        :web-tor {:auth :costume}}}}}
                                     {:web {:type :web} :web-tor {:type :web}}
                                     {:a {:interface :web-tor}}))
        "a declared costume rides only the instance it is declared for")
    (is (= {:a {:web {:auth :costume}}}
           (planner/subject-sessions {:subjects {:a {:instances [{:id :p :wears :p}] :session {:web {:auth :costume}}}}}
                                     interfaces {}))
        "a persona's :wears is not the type's (call f)"))
  (testing "the flat pre-S10 form resolves to nothing"
    (is (= {:a :unprovisionable}
           (planner/subject-sessions {:subjects {:a {:session {:auth :none}}}} interfaces {})))))

(deftest a-session-key-declares-where-a-type-exists
  ;; Pin 5 (Chair 11-13 22:59): a type with sessions is enumerated only on
  ;; the instances it names; a type with no session anywhere is enumerated
  ;; everywhere, counted by name (R10).
  (let [two {:web {:type :web} :web-tor {:type :web}}
        intents (assoc-in @fixture-intents [:regions "Login" :location :web-tor] {:path "/login"})
        g (with-subjects @fixture-glossary {:tor-guest {:desc "arrives through the proxy"
                                                        :session {:web-tor {:auth :none}}}})
        plan (fixture-plan :glossary g :intents intents :interfaces two)
        pairs (set (map (fn [c] [(get-in c [:cell :subject]) (get-in c [:cell :interface])]) (checks-at plan "Login")))]
    (is (= #{[:guest :web] [:member :web] [:admin :web] [:bot :web] [:bot :web-tor] [:tor-guest :web-tor]} pairs)
        "the unsessioned pairs are absent; the unprovisionable bot is on both doors")
    (is (not-any? #(= :unprovisionable (:session %))
                  (filter #(not= :bot (get-in % [:cell :subject])) (:cells plan)))
        "no stamp for a declared type")
    (is (not (contains? (:bounds plan) :unprovisionable-on)))
    (is (= [:member :bot] (get-in plan [:bounds :unprovisionable])) "the costume type and the type with no session anywhere")
    (is (= [:bot] (planner/sessionless-types plan)) "the types with no session anywhere: a row of their own")
    (is (= 2 (:unprovisionable (:summary plan))))
    (is (= 6 (count (filter #(= :allowed (:check %)) (checks-at plan "Login"))))
        "Login :any — four on :web, bot and tor-guest on :web-tor")
    (is (= [{:subject :guest :interface :web :auth :none}
            {:subject :member :interface :web :auth :costume :wears :member}
            {:subject :admin :interface :web :auth {:macro "admin logs in"}}
            {:subject :tor-guest :interface :web-tor :auth :none}]
           (:session-rows plan))
        "the sessions table: every declared type × instance, bot absent")
    (is (= ["  sessions (type · instance · login):"
            "    guest      web       anonymous"
            "    member     web       costume member"
            "    admin      web       macro"
            "    tor-guest  web-tor   anonymous"]
           (plan-view/session-lines (:session-rows plan))))))

(deftest the-sessions-table-reads-the-costume-layer
  (is (= ["  sessions (type · instance · login):"
          "    reviewer  web       macro, wears annotation-extension"
          "    auditor   web       fn"]
         (plan-view/session-lines [{:subject :reviewer :interface :web :auth {:macro "m"} :wears :annotation-extension}
                                   {:subject :auditor :interface :web :auth {:fn 'a.b/c}}])))
  (is (= ["  sessions (type · instance · login):" "    none"] (plan-view/session-lines []))))

(deftest a-worn-costume-absent-from-the-config-warns
  (let [plan (fixture-plan :costumes {})
        w (first (filter #(= :expectations/costume-undeclared (:type %)) (:warnings plan)))]
    (is (some? w))
    (is (= :member (:subject w)))
    (is (= :member (:costume w)))
    (is (= "glossary/subjects.edn" (get-in w [:def-site :file])))
    (is (= 8 (get-in w [:def-site :line])) "the type's line")
    (is (re-find #"add :costumes" (:message w)))
    (is (empty? (filter #(= :expectations/costume-undeclared (:type %)) (:warnings (fixture-plan))))
        "declared: silent")))

;; -----------------------------------------------------------------------------
;; Recognition (S11, pin 1)
;; -----------------------------------------------------------------------------

(deftest recognition-grade-rides-every-door-and-matrix-line
  (let [plan (fixture-plan)
        grade (fn [region] (set (map :recognition (filter #(= :direct (get-in % [:cell :door])) (checks-at plan region)))))]
    (is (= #{:landmark} (grade "Admin")))
    (is (= #{:landmark} (grade "Dashboard")))
    (is (= #{:address-only}
           (set (map :recognition
                     (filter #(= :direct (get-in % [:cell :door]))
                             (checks-at (fixture-plan :intents (update-in @fixture-intents [:regions "Dashboard"] dissoc :landmark))
                                        "Dashboard")))))
        "no :landmark declared → address-only")
    (is (= #{:landmark} (grade "Login")))
    (is (= #{:user-table} (:landmark (first (checks-at plan "Admin")))))
    (is (= [[:landmark #{:user-table}] [:landmark #{:greeting}] [:landmark #{:submit}]]
           (mapv (juxt :recognition :landmark) (remove :control? (:matrix plan))))
        "the page lines; a control line recognizes no page")
    (is (not-any? #(contains? % :recognition) (filter #(= :presence (:check %)) (:cells plan)))
        "a presence check recognizes no page")))

(deftest recognition-is-per-door-a-landmark-without-a-binding-there-is-address-only
  (let [two {:web {:type :web} :web-tor {:type :web}}
        intents (assoc-in @fixture-intents [:regions "Admin" :location :web-tor] {:path "/admin"})
        g (assoc-in @fixture-glossary [:subjects :admin :session :web-tor] {:auth {:macro "admin logs in"}})
        plan (fixture-plan :glossary g :intents intents :interfaces two)
        by-door (into {} (map (fn [c] [(get-in c [:cell :interface]) (:recognition c)]))
                      (filter #(= :admin (get-in % [:cell :subject])) (checks-at plan "Admin")))]
    (is (= {:web :landmark :web-tor :address-only} by-door)
        "pin 1: user-table binds :web only, so the :web-tor door is address-only — not an error")
    (is (= :address-only (:recognition (first (:matrix plan)))) "a page is landmark grade only when every door is")
    (is (= [{:page "Admin" :interface :web-tor}]
           (get-in plan [:bounds :address-only])))
    (is (= 1 (:address-only-pages (:summary plan))))))

;; -----------------------------------------------------------------------------
;; Proving pages and the bracket (S6)
;; -----------------------------------------------------------------------------

(deftest proving-pages-are-the-difference-at-landmark-grade
  (let [{:keys [proving bounds errors]} (fixture-plan)]
    (is (= [{:subject :member :interface :web :pages ["Dashboard"] :would-prove [] :reason nil}
            {:subject :admin :interface :web :pages ["Admin" "Dashboard"] :would-prove [] :reason nil}]
           proving)
        "guest (:auth :none) needs no proof; bot has no login; Login is :any so it separates nobody")
    (is (= [] (:no-proving-page bounds)))
    (is (= [] errors))))

(deftest a-type-with-a-login-and-no-proving-page-is-a-planning-error
  ;; S13 as amended (Chair 11-14): take Dashboard's landmark away and the
  ;; member — allowed only there and on Login — has no page at landmark grade
  ;; that separates it from the guest. The member logs in by costume, so
  ;; give it a recipe here: a type this release CAN run.
  (let [intents (update-in @fixture-intents [:regions "Dashboard"] dissoc :landmark)
        g (-> @fixture-glossary
              (assoc-in [:subjects :member :session] {:web {:auth {:macro "admin logs in"}}})
              (update-in [:subjects :member] dissoc :wears))
        plan (fixture-plan :intents intents :glossary g)
        [err :as errors] (:errors plan)]
    (is (= [{:subject :member :interface :web :pages [] :would-prove ["Dashboard"] :reason :address-only}]
           (get-in plan [:bounds :no-proving-page])))
    (is (= 1 (count errors)))
    (is (= :expectations/no-proving-page (:type err)))
    (is (= "user type :member has a login but no proving page on web — Dashboard would prove it: add :landmark to the intent — a denial of a user never shown to be logged in proves nothing"
           (:message err)))
    (is (= {:file "glossary/subjects.edn" :line 8} (:def-site err)) "the type's own glossary line")
    (is (= [:member :web :address-only ["Dashboard"]] ((juxt :subject :interface :reason :would-prove) err)))
    (is (= 1 (:address-only-pages (:summary plan))))
    (is (not (contains? (:summary plan) :no-proving-page)) "no count: it is an error, not a number")))

(deftest a-gap-with-no-proving-page-is-the-warned-gap-not-an-error
  ;; sl-lmdi (e), the Chair's F9 razor: a type this release cannot run is a
  ;; gap known before the run — the exit code does not move, so no type has
  ;; to be commented out. Every gap kind: a costume login, a :wears layer, a
  ;; recipe that acts as a wearing persona.
  (let [intents (update-in @fixture-intents [:regions "Dashboard"] dissoc :landmark)
        recipe-member (fn [g] (assoc-in g [:subjects :member :session] {:web {:auth {:macro "admin logs in"}}}))]
    (doseq [[label opts]
            [["a costume login" {}]
             ["a :wears layer beside a recipe" {:glossary (recipe-member @fixture-glossary)}]
             ["a recipe that acts as a wearing persona"
              {:glossary (-> @fixture-glossary recipe-member (update-in [:subjects :member] dissoc :wears))
               :persona-wears [{:type :member :recipe "admin logs in" :persona :member/mia :wears :mia-jacket}]}]]]
      (testing label
        (let [plan (apply fixture-plan (mapcat identity (merge {:intents intents} opts)))
              member-gap (some #(when (= :member (:subject %)) %) (:gaps plan))]
          (is (= [] (:errors plan)) "no planning error: the run is not stopped")
          (is (some? member-gap) "the gap names the member, with the checks it costs")
          (is (= [:member :web :address-only] ((juxt :subject :interface :reason) (first (get-in plan [:bounds :no-proving-page]))))
              "still a fact in the bounds")
          (is (some #{:member} (get-in plan [:bounds :unprovisionable]))))))))

(deftest the-fixture-brackets-the-member-with-a-revisit-and-the-admin-with-two-pages
  (let [plan (fixture-plan)]
    (is (= [["Dashboard"] ["Admin" "Dashboard"]] (mapv :pages (:proving plan))))
    (testing "the member's bracket: one proving page → the revisit closes it"
      (is (= [["Dashboard" :member :first false] ["Admin" :member nil false] ["Nav.admin-link" :member nil false]
              ["Login" :member nil false] ["Dashboard" :member :last true]]
             (vec (filter #(= :member (second %)) (order plan))))))
    (testing "the admin's bracket: Admin first, its shown control in the middle, Dashboard last, no revisit"
      (is (= [["Admin" :admin :first false] ["Nav.admin-link" :admin nil false] ["Login" :admin nil false] ["Dashboard" :admin :last false]]
             (vec (filter #(= :admin (second %)) (order plan))))))
    (is (= 17 (:cells (:summary plan))))
    (is (= 18 (count (:cells plan))))))

(deftest the-revisit-is-a-whole-check-outside-the-counts
  (let [plan (fixture-plan)
        [opener closer] (filter #(and (= :member (get-in % [:cell :subject])) (= "Dashboard" (get-in % [:cell :region]))) (:cells plan))]
    (is (= :first (:proves opener)))
    (is (= :last (:proves closer)))
    (is (true? (:revisit closer)))
    (is (= (dissoc opener :proves) (dissoc closer :proves :revisit)) "same identity, same record, same session")
    (is (= 7 (:allowed-checks (:summary plan))) "counted once")
    (is (= 17 (count (identities plan))))))

(deftest no-anonymous-type-on-the-instance-means-nothing-proves-and-says-so
  (let [g (with-subjects @fixture-glossary {:guest {:desc "now a member too" :session {:web {:auth {:macro "admin logs in"}}}}})
        plan (fixture-plan :glossary g)]
    (is (every? #(= :no-anonymous-type (:reason %)) (:proving plan)))
    (is (= [:guest :member :admin] (mapv :subject (:proving plan))))
    (is (= [:guest :admin] (mapv :subject (:errors plan)))
        "a planning error per type it can run (S13 as amended); the member logs in by costume, a gap (sl-lmdi e)")
    (is (every? #(str/includes? (:message %) "no anonymous type is declared on web; declare one with :session {web {:auth :none}}")
                (:errors plan)))
    (is (not-any? #(str/includes? % "no proving page") (plan-view/bounds-lines (:bounds plan)))
        "the bounds no longer carry it")))

(deftest no-separating-page-is-its-own-reason
  ;; the member gets a recipe: a costume login is a gap, never this error
  ;; (sl-lmdi e)
  (let [exp (-> @fixture-expectations
                (assoc-in [:data :allowed] {"Admin" #{:admin} "Dashboard" #{:admin :member :guest} "Login" :any})
                (assoc :indexed nil :content nil))
        g (-> @fixture-glossary
              (assoc-in [:subjects :member :session] {:web {:auth {:macro "admin logs in"}}})
              (update-in [:subjects :member] dissoc :wears))
        plan (fixture-plan :expectations exp :glossary g)
        member (first (filter #(= :member (:subject %)) (:proving plan)))]
    (is (= :no-separating-page (:reason member)))
    (is (= [] (:would-prove member)))
    (is (some #(str/includes? (:message %) "user type :member has a login but no proving page on web — no page separates it from an anonymous visitor")
              (:errors plan)))))

(deftest two-anonymous-types-that-disagree-prove-nothing-there
  (let [g (with-subjects @fixture-glossary {:bot {:desc "an anonymous crawler" :session {:web {:auth :none}}}})
        exp (-> @fixture-expectations
                (assoc-in [:data :allowed] {"Admin" #{:admin :bot} "Dashboard" #{:admin :member} "Login" :any})
                (assoc :indexed nil :content nil))
        plan (fixture-plan :glossary g :expectations exp)
        admin (first (filter #(= :admin (:subject %)) (:proving plan)))]
    (is (= ["Dashboard"] (:pages admin)) "bot (anonymous) is let into Admin, guest is not — Admin separates no longer; Dashboard still does")
    (is (= [] (:would-prove admin)))
    (is (= [] (:errors plan)))))

(deftest anonymous-and-unprovisionable-types-keep-file-order
  (let [plan (fixture-plan)]
    (is (= ["Admin" "Dashboard" "Login" "Nav.admin-link" "Nav.dashboard-link"] (mapv first (filter #(= :guest (second %)) (order plan))))
        "pages in file order, then the control line's check, then the hand row's")
    (is (= ["Admin" "Dashboard" "Login" "Nav.admin-link"] (mapv first (filter #(= :bot (second %)) (order plan)))))
    (is (every? #(nil? (:proves %)) (concat (of-subject plan :guest) (of-subject plan :bot))))))

;; -----------------------------------------------------------------------------
;; The matrix and its warnings
;; -----------------------------------------------------------------------------

(deftest matrix-one-entry-per-measured-page
  (let [{:keys [matrix]} (fixture-plan)]
    (is (= ["Admin" "Dashboard" "Login" "Nav.admin-link"] (mapv :page matrix)) "the pages, then the control lines (S18)")
    (is (= {:page "Nav.admin-link" :control? true :any? false :allowed [:member :admin]
            :denied [{:subject :guest :expected :denied/absent :interface :web}
                     {:subject :bot :expected :denied/absent :interface :web}]}
           (last matrix)))
    (is (= {:page "Admin" :any? false :recognition :landmark :landmark #{:user-table} :allowed [:admin]
            :denied [{:subject :guest :expected :denied/redirect :interface :web}
                     {:subject :member :expected :denied/forbidden :interface :web}
                     {:subject :bot :expected :denied/redirect :interface :web}]}
           (first matrix)))
    (is (= {:page "Login" :any? true :recognition :landmark :landmark #{:submit}
            :allowed [:guest :member :admin :bot] :denied []}
           (nth matrix 2)))))

(deftest unmeasured-page-is-a-warning-and-zero-checks
  (let [{:keys [warnings] :as plan} (fixture-plan)]
    (is (= [:expectations/page-unmeasured] (mapv :type warnings)))
    (is (= "Reports" (:region (first warnings))))
    (is (= {:file "expectations.edn" :line 19} (:def-site (first warnings))) "the :allowed section's line")
    (is (re-find #"UNMEASURED" (:message (first warnings))))
    (is (empty? (checks-at plan "Reports")))))

(deftest an-empty-set-denies-every-type-and-is-named-not-warned
  (let [plan (fixture-plan :expectations (with-allowed @fixture-expectations {"Reports" #{}}))]
    (is (= 4 (count (checks-at plan "Reports"))))
    (is (every? #(= :denial (:check %)) (checks-at plan "Reports")))
    (testing "S22 (sl-tf6n): a claim about an ADDRESS — every denial there carries the mark, and nothing else does"
      (is (every? :nobody-let-in (checks-at plan "Reports")))
      (is (not-any? :nobody-let-in (checks-at plan "Admin"))))
    (is (= ["Reports"] (get-in plan [:bounds :no-allowed-type])))
    (is (= [] (get-in plan [:bounds :unmeasured])))
    (is (empty? (:warnings plan)) "declared, so nothing to warn about")
    (is (= {:page "Reports" :any? false :recognition :address-only :landmark nil :allowed [] :denied
            [{:subject :guest :expected :denied/redirect :interface :web}
             {:subject :member :expected :denied/forbidden :interface :web}
             {:subject :admin :expected :denied/redirect :interface :web}
             {:subject :bot :expected :denied/redirect :interface :web}]}
           (first (filter #(= "Reports" (:page %)) (:matrix plan)))))))

(defn- with-not-checked
  "The fixture expectations with a `:not-checked` section (the index then no
   longer vouches for the order; the map's own order is used)."
  [exp m]
  (-> exp (assoc-in [:data :not-checked] m) (assoc :indexed nil :content nil)))

(deftest a-page-declared-not-checked-is-named-in-the-bounds-and-never-warned
  ;; S20 (sl-tf6n): the inverse of the UNMEASURED warning — the author says
  ;; so in source, and every surface carries the page and the reason
  (let [plan (fixture-plan :expectations (with-not-checked @fixture-expectations
                                           (array-map "Reports" "needs a cart; no cold door")))]
    (is (= [] (get-in plan [:bounds :unmeasured])) "out of the unmeasured list")
    (is (= [{:page "Reports" :reason "needs a cart; no cold door"}] (get-in plan [:bounds :not-checked])))
    (is (empty? (:warnings plan)) "no warning: the author declared it")
    (is (empty? (checks-at plan "Reports")) "no check is planned")
    (is (= 1 (get-in plan [:summary :not-checked])))
    (is (= 0 (get-in plan [:summary :unmeasured])))
    (testing "the bounds line, with the reason, on the plan view"
      (is (some #(= "    pages declared not checked (reason in source): Reports (needs a cart; no cold door)" %)
                (plan-view/lines plan)))
      (is (some #(= "    pages with a door that :allowed never mentions (UNMEASURED): none" %)
                (plan-view/lines plan))))
    (testing "the key/value surface (the JUnit property)"
      (is (= ["not-checked" "Reports (needs a cart; no cold door)"]
             (first (filter #(= "not-checked" (first %)) (plan-view/bounds-entries (:bounds plan)))))))
    (testing "the fixture as committed: none"
      (is (= [] (get-in (fixture-plan) [:bounds :not-checked])))
      (is (some #(= "    pages declared not checked (reason in source): none" %) (plan-view/lines (fixture-plan)))))))

(deftest a-not-checked-page-with-no-door-is-inert-and-says-so
  (let [plan (fixture-plan :expectations (with-not-checked @fixture-expectations {"Nav" "a shared region"}))
        w (first (filter #(= :expectations/not-checked-no-door (:type %)) (:warnings plan)))]
    (is (some? w))
    (is (= "Nav" (:region w)))
    (is (re-find #":not-checked names Nav, which has no door" (:message w)))))

(deftest a-costume-on-an-interface-whose-adapter-cannot-attach-one-is-a-planning-error
  ;; sl-tf6n, option (a) of sl-bbqb, registry-aware since sl-3j7c: the member
  ;; wears :member; on an interface whose adapter the registry knows and
  ;; which has no :costume-attach that is refused at plan time, naming the
  ;; interface and the cause
  (let [plan (fixture-plan :interfaces {:web {:type :web :adapter :sms-mock}})
        e (first (filter #(= :expectations/costume-not-attachable (:type %)) (:errors plan)))]
    (is (some? e))
    (is (= {:subject :member :costume :member :interface :web :adapter :sms-mock}
           (select-keys e [:subject :costume :interface :adapter])))
    (is (= "subject :member wears costume :member on interface :web (adapter :sms-mock) — that adapter cannot wear a costume (no :costume-attach); run this type on a browser interface or drop :wears"
           (:message e)))
    (is (= {:file "glossary/subjects.edn" :line 8} (:def-site e)) "the type's line")
    (testing "WebDriver, Playwright (sl-3j7c), and the test mocks, are untouched"
      (doseq [adapter [:etaoin :playwright :fakeweb]]
        (is (empty? (filter #(= :expectations/costume-not-attachable (:type %))
                            (:errors (fixture-plan :interfaces {:web {:type :web :adapter adapter}}))))
            (str adapter))))))

(deftest an-allowed-line-for-a-page-with-no-door-is-inert-and-says-so
  (let [plan (fixture-plan :expectations (with-allowed @fixture-expectations {"Nav" :any "Reports" #{:admin}}))]
    (is (= [:expectations/allowed-no-door] (mapv :type (:warnings plan))))
    (is (= "Nav" (:region (first (:warnings plan)))))
    (is (not-any? #(= :direct (get-in % [:cell :door])) (checks-at plan "Nav"))
        "no door, no direct check; the element row's presence checks are untouched")))

(deftest a-parametric-page-stays-no-instance-mentioned-or-not
  (let [plan (fixture-plan :expectations (with-allowed @fixture-expectations {"Article" :any "Reports" #{:admin}}))]
    (is (empty? (checks-at plan "Article")))
    (is (= ["Article"] (get-in plan [:bounds :underivable-no-instance])))
    (is (empty? (:warnings plan)) "mentioning it changes nothing, so omission is not unmeasured either")
    (is (= #{:title} (loader/get-landmark @fixture-intents "Article")) "the landmark is legal on a parametric region")))

(deftest any-includes-the-unprovisionable-type
  (let [plan (fixture-plan)
        bot (first (filter #(= :bot (get-in % [:cell :subject])) (checks-at plan "Login")))]
    (is (= :allowed (:expected bot)))
    (is (= :unprovisionable (:session bot)) "enumerated and stamped; the bounds name the type")))

;; -----------------------------------------------------------------------------
;; Rows
;; -----------------------------------------------------------------------------

(deftest a-set-subject-row-grades-every-member
  (let [plan (fixture-plan :expectations
                           (with-rows (with-allowed @fixture-expectations {"Reports" #{:admin}})
                             {:region "Dashboard" :subject #{:guest :bot}
                              :expect #{:denied/redirect :denied/forbidden}}))
        dash (checks-at plan "Dashboard")
        graded (filter #(contains? #{:guest :bot} (get-in % [:cell :subject])) dash)]
    (is (= 2 (count graded)))
    (is (every? #(and (= #{:denied/redirect :denied/forbidden} (:expected %)) (= :cell (:expected-from %))) graded))
    (is (= 5 (:exception-cells (:summary plan)))
        "two graded by the row + member@Admin and member@Reports by subject default + the hand-written element row")))

(deftest the-twin-of-a-denial-is-the-pages-allowed-types
  (let [plan (fixture-plan)
        admin-guest (first (filter #(= :guest (get-in % [:cell :subject])) (checks-at plan "Admin")))
        dash-guest (first (filter #(= :guest (get-in % [:cell :subject])) (checks-at plan "Dashboard")))]
    (is (= {:subjects [:admin]} (:twin admin-guest)))
    (is (= {:subjects [:member :admin]} (:twin dash-guest)))))

(deftest doors-are-per-web-instance
  (let [ds (planner/doors @fixture-intents {:web {:type :web} :web-tor {:type :web} :sms {:type :sms}})]
    (is (= {"Admin" [{:kind :direct :interface :web :path "/admin" :parametric? false
                      :recognition :landmark :landmark #{:user-table}}]}
           (select-keys ds ["Admin"])))
    (is (true? (get-in ds ["Article" 0 :parametric?])))
    (is (not (contains? ds "Nav"))))
  (testing "a page located on two web instances has two doors; a check per instance"
    (let [two {:web {:type :web} :web-tor {:type :web}}
          intents (assoc-in @fixture-intents [:regions "Admin" :location :web-tor] {:path "/admin"})
          g (update @fixture-glossary :subjects
                    (fn [s] (-> s
                                (assoc-in [:guest :session :web-tor] {:auth :none})
                                (assoc-in [:admin :session :web-tor] {:auth {:macro "admin logs in"}}))))
          plan (fixture-plan :glossary g :intents intents :interfaces two)]
      (is (= 2 (count (get (planner/doors intents two) "Admin"))))
      (is (= 7 (count (remove :revisit (checks-at plan "Admin"))))
          "four on :web; guest, admin and the unprovisionable bot on :web-tor — member declares no session there (pin 5)")
      (is (= #{:web :web-tor} (set (map #(get-in % [:cell :interface]) (checks-at plan "Admin"))))))))

;; -----------------------------------------------------------------------------
;; Determinism
;; -----------------------------------------------------------------------------

(deftest two-loads-print-the-same-plan
  (let [a (planner/plan {:glossary @fixture-glossary :intents @fixture-intents :interfaces interfaces :costumes costumes
                         :expectations (read-fixture-expectations) :circumstance nil})
        b (planner/plan {:glossary @fixture-glossary :intents @fixture-intents :interfaces interfaces :costumes costumes
                         :expectations (read-fixture-expectations) :circumstance nil})]
    (is (= a b))
    (is (= (plan-view/lines a) (plan-view/lines b)))))

(defn- synthetic-intents [regions]
  {:intents regions
   :regions (into {} (map (fn [r] [r {:location {:web {:path (str "/" r)}}
                                      :elements #{"body"} :collections {}}])) regions)
   :lookup (into {} (map (fn [r] [[r "body"] {:bindings {:web {:css "body"}}}])) regions)})

(deftest a-ten-page-allowed-keeps-the-authors-order
  ;; Ten entries: past the array-map threshold, the EDN reader hands back a
  ;; hash map, so the file order can only come from the index pass.
  (let [pages (mapv #(str "P" %) (range 10))
        written (vec (reverse pages))
        text (str "{:expectations/version 1\n :default {:expect :denied/x}\n"
                  " :denial-classes {:denied/x {:desc \"x\" :signatures {:web {:element-absent true}}}}\n"
                  " :allowed {" (str/join "\n           " (map #(str (pr-str %) " :any") written)) "}\n"
                  " :cells []}")
        dir (fs/create-temp-dir {:prefix "sl-allowed-order"})
        path (str (fs/path dir "expectations.edn"))
        _ (spit path text)
        exp (:ok (x/read-file path))
        plan (planner/plan {:glossary {:subjects {:g {:session {:web {:auth :none}}}}}
                            :intents (synthetic-intents pages)
                            :interfaces interfaces :expectations exp :circumstance nil})]
    (is (= written (mapv :page (:matrix plan))))
    (is (= written (mapv first (planner/allowed-pages exp))))
    (is (= written (mapv #(get-in % [:cell :region]) (:cells plan))))))

;; -----------------------------------------------------------------------------
;; Properties — the enumeration rule, pinned mechanically
;; -----------------------------------------------------------------------------

(defn- synthetic-world
  "`n-subjects` anonymous types (:s0 …), `n-regions` located pages (R0 …),
   page i allowing exactly type (i mod n). Returns the planner input minus
   :expectations, plus the allowed map to build one from."
  [n-subjects n-regions]
  (let [subjects (mapv #(keyword (str "s" %)) (range n-subjects))
        regions (mapv #(str "R" %) (range n-regions))]
    {:glossary {:subjects (into {} (map (fn [s] [s {:desc (name s) :session {:web {:auth :none}}}])) subjects)}
     :intents (synthetic-intents regions)
     :interfaces interfaces
     :subjects subjects :regions regions
     :allowed (into {} (map-indexed (fn [i r] [r #{(nth subjects (mod i n-subjects))}]) regions))}))

(defn- expectations-with [default per-subject allowed]
  {:data {:expectations/version 1
          :default {:expect default}
          :defaults (into {} (map (fn [s] [s {:expect :denied/forbidden}])) per-subject)
          :denial-classes {:denied/redirect {:desc "r" :signatures {:web {:element-absent true}}}
                           :denied/forbidden {:desc "f" :signatures {:web {:region-visible "R0"}}}}
          :allowed allowed
          :cells []}
   :indexed nil
   :content nil
   :path "expectations.edn"})

(deftest every-pair-is-one-check-and-a-subject-default-beats-the-global
  (let [result
        (tc/quick-check
         60
         (prop/for-all [n-subjects (gen/choose 1 5)
                        n-regions (gen/choose 1 5)
                        graded-idx (gen/vector (gen/choose 0 4))]
           (let [{:keys [subjects regions allowed] :as world} (synthetic-world n-subjects n-regions)
                 graded (set (keep #(nth subjects % nil) graded-idx))
                 plan (planner/plan (assoc world :expectations (expectations-with :denied/redirect graded allowed)))
                 cells (:cells plan)]
             (and
              ;; every (page × type) is exactly one check; anonymous types have no bracket, so no revisit
              (= (* (count regions) (count subjects)) (count cells))
              (= (count regions) (:allowed-checks (:summary plan)))
              (= (* (count regions) (dec (count subjects))) (:denial-checks (:summary plan)))
              ;; allowed iff in the page's set; a denial's class is the subject default when one exists, else the global
              (every? (fn [{:keys [cell check expected expected-from]}]
                        (if (contains? (get allowed (:region cell)) (:subject cell))
                          (and (= :allowed check) (= :allowed expected) (= :allowed expected-from))
                          (if (contains? graded (:subject cell))
                            (and (= :denial check) (= :denied/forbidden expected) (= :subject-default expected-from))
                            (and (= :denial check) (= :denied/redirect expected) (= :default expected-from)))))
                      cells)
              ;; nothing is unmeasured: every page is mentioned
              (zero? (:unmeasured (:summary plan)))
              ;; nobody logs in, so nobody needs proof
              (empty? (:errors plan))))))]
    (is (true? (:pass? result)) (pr-str result))))

(deftest adding-a-subject-type-adds-one-denial-per-page-and-moves-no-exception
  (let [result
        (tc/quick-check
         40
         (prop/for-all [n-subjects (gen/choose 1 4)
                        n-regions (gen/choose 1 5)]
           (let [{:keys [allowed] :as world} (synthetic-world n-subjects n-regions)
                 exp (expectations-with :denied/redirect #{} allowed)
                 before (planner/plan (assoc world :expectations exp))
                 grown (update-in world [:glossary :subjects] assoc :newcomer {:desc "new" :session {:web {:auth :none}}})
                 after (planner/plan (assoc grown :expectations exp))]
             (and (= (+ (count (:cells before)) n-regions) (count (:cells after)))
                  (= (:allowed-checks (:summary before)) (:allowed-checks (:summary after)))
                  (= (:exception-cells (:summary before)) (:exception-cells (:summary after)))
                  (= 0 (:exception-cells (:summary after)))
                  ;; the new column is all default-deny inventory (E1: it teaches nothing)
                  (every? #(and (= :denial (:check %)) (= :default (:expected-from %)))
                          (filter #(= :newcomer (get-in % [:cell :subject])) (:cells after)))))))]
    (is (true? (:pass? result)) (pr-str result))))

(deftest a-logging-in-type-proves-on-every-landmark-page-that-separates-it
  ;; In the synthetic world one anonymous type :s0 and one logging-in :m;
  ;; every page is landmark grade; :m is allowed on every page, :s0 on the
  ;; even ones. The odd pages prove; the bracket opens on the first and
  ;; closes on the last (or revisits the only one).
  (let [result
        (tc/quick-check
         40
         (prop/for-all [n-regions (gen/choose 1 6)]
           (let [regions (mapv #(str "R" %) (range n-regions))
                 intents (-> (synthetic-intents regions)
                             (update :regions #(into {} (map (fn [[r v]] [r (assoc v :landmark #{:body})])) %)))
                 allowed (into {} (map-indexed (fn [i r] [r (if (even? i) #{:s0 :m} #{:m})]) regions))
                 plan (planner/plan {:glossary {:subjects {:s0 {:session {:web {:auth :none}}}
                                                           :m {:session {:web {:auth {:macro "x"}}}}}}
                                     :intents intents :interfaces interfaces
                                     :expectations (expectations-with :denied/redirect #{} allowed)})
                 odd (vec (keep-indexed (fn [i r] (when (odd? i) r)) regions))
                 m-cells (filter #(= :m (get-in % [:cell :subject])) (:cells plan))
                 proof (first (:proving plan))]
             (and (= odd (:pages proof))
                  (= (* 2 n-regions) (:cells (:summary plan)))
                  (if (seq odd)
                    (and (= :first (:proves (first m-cells)))
                         (= (first odd) (get-in (first m-cells) [:cell :region]))
                         (= :last (:proves (last m-cells)))
                         (= (last odd) (get-in (last m-cells) [:cell :region]))
                         (= (= 1 (count odd)) (boolean (:revisit (last m-cells))))
                         ;; n allowed checks, plus the closing revisit only when one page proves
                         (= (+ n-regions (if (= 1 (count odd)) 1 0)) (count m-cells)))
                    (and (= :no-separating-page (:reason proof))
                         (every? #(nil? (:proves %)) m-cells)))))))]
    (is (true? (:pass? result)) (pr-str result))))

(deftest exception-cells-count-the-graded-denials
  (let [{:keys [allowed] :as world} (synthetic-world 3 2)
        exp (-> (expectations-with :denied/redirect #{:s1} allowed)
                (assoc-in [:data :cells] [{:region "R1" :subject :s2 :expect #{:denied/redirect :denied/forbidden}}]))
        plan (planner/plan (assoc world :expectations exp))]
    ;; R0 allows s0: s1 (subject default) s2 (global). R1 allows s1: s0 (global), s2 (row, a set).
    (is (= 6 (:cells (:summary plan))))
    (is (= 2 (:allowed-checks (:summary plan))))
    (is (= 4 (:denial-checks (:summary plan))))
    (is (= 2 (:exception-cells (:summary plan))) "s1@R0 by subject default + s2@R1 by row; the allowed lines are policy, not exceptions")
    (is (= #{:denied/redirect :denied/forbidden}
           (:expected (first (filter #(= [:s2 "R1"] [(get-in % [:cell :subject]) (get-in % [:cell :region])]) (:cells plan))))))))

;; -----------------------------------------------------------------------------
;; Controls as keys in :allowed (S18, sl-ilq3)
;; -----------------------------------------------------------------------------

(defn- control-checks [plan ref]
  (filter #(= ref (get-in % [:cell :element])) (:cells plan)))

(defn- by-subject [checks t]
  (first (filter #(= t (get-in % [:cell :subject])) checks)))

(deftest a-control-line-derives-a-shown-check-per-listed-type-and-a-refusal-for-the-rest
  (let [plan (fixture-plan)
        cs (control-checks plan "Nav.admin-link")]
    (is (= 4 (count cs)) "every type that exists on :web")
    (is (every? #(= :presence (:check %)) cs))
    (testing "listed types: SHOWN, from the :allowed line"
      (doseq [t [:member :admin]]
        (is (= [:present :allowed 22] ((juxt :expected :expected-from :expected-at) (by-subject cs t))) (str t))))
    (testing "the rest: the element default, from the :default line (not a graded exception)"
      (doseq [t [:guest :bot]]
        (is (= [:denied/absent :element-default 9] ((juxt :expected :expected-from :expected-at) (by-subject cs t))) (str t))))
    (testing "every one carries the page it is looked for on (S19): Nav has no door — the session's first proving page, else its first allowed page"
      (is (= "Login" (:on-page (by-subject cs :guest))))
      (is (= "Dashboard" (:on-page (by-subject cs :member))))
      (is (= "Admin" (:on-page (by-subject cs :admin)))))
    (testing "the twin is who is shown it"
      (is (= {:subjects [:member :admin]} (:twin (by-subject cs :guest)))))))

(deftest a-cells-row-for-a-listed-control-is-the-exception-for-that-type
  (let [plan (fixture-plan :expectations (with-rows @fixture-expectations
                                           {:element "Nav.admin-link" :subject :bot :expect :denied/absent}))
        cs (control-checks plan "Nav.admin-link")]
    (is (= 4 (count cs)) "no extra check: the row grades the bot's refusal, it does not add one")
    (is (= :cell (:expected-from (by-subject cs :bot))))
    (is (= :element-default (:expected-from (by-subject cs :guest))))
    (is (= 3 (:exception-cells (:summary plan))) "the graded row counts as an exception")))

(deftest any-and-the-empty-set-on-a-control
  (testing ":any — every type is shown it; no refusal check at all"
    (let [plan (fixture-plan :expectations (with-allowed @fixture-expectations {"Nav.admin-link" :any}))
          cs (control-checks plan "Nav.admin-link")]
      (is (= 4 (count cs)))
      (is (every? #(= :present (:expected %)) cs))
      (is (= 4 (:control-shown-checks (:summary plan))))))
  (testing "#{} — nobody is shown it; a refusal check per type, none of them ever corroborated"
    (let [plan (fixture-plan :expectations (with-allowed @fixture-expectations {"Nav.admin-link" #{}}))
          cs (control-checks plan "Nav.admin-link")]
      (is (= 4 (count cs)))
      (is (every? #(= :denied/absent (:expected %)) cs))
      (is (= 0 (:control-shown-checks (:summary plan)))))))

(deftest per-subject-defaults-never-reach-a-control
  ;; the fixture's :defaults grades the member :denied/forbidden on pages;
  ;; refused a control, the member would get the element default
  (let [plan (fixture-plan :expectations (with-allowed @fixture-expectations {"Nav.admin-link" #{:admin}}))
        member (by-subject (control-checks plan "Nav.admin-link") :member)]
    (is (= [:denied/absent :element-default] ((juxt :expected :expected-from) member)))))

(deftest the-hand-written-row-still-enumerates-for-an-unlisted-control
  (let [plan (fixture-plan)
        cs (control-checks plan "Nav.dashboard-link")]
    (is (= 1 (count cs)))
    (is (= [:guest :denied/absent :cell "Login"]
           ((juxt #(get-in % [:cell :subject]) :expected :expected-from :on-page) (first cs))))
    (is (not-any? #(= "Nav.dashboard-link" (:page %)) (:matrix plan)) "a hand row is not a matrix line")))

(deftest a-control-binds-per-instance
  ;; a second web instance with a door to Admin but no Nav bindings: the bot
  ;; (which exists everywhere) gets its Admin check there and no control
  ;; check, and no error either
  (let [plan (fixture-plan :interfaces {:web {:type :web} :web-tor {:type :web}}
                           :intents (assoc-in @fixture-intents [:regions "Admin" :location :web-tor] {:path "/admin"}))
        tor (filter #(= :web-tor (get-in % [:cell :interface])) (:cells plan))]
    (is (= [["Admin" :bot]] (mapv (juxt #(get-in % [:cell :region]) #(get-in % [:cell :subject])) tor))
        "the bot's page check is there")
    (is (not-any? #(get-in % [:cell :element]) tor) "no binding on :web-tor, no control check there")
    (is (= 4 (count (control-checks plan "Nav.admin-link"))) "the :web checks are untouched")))

(deftest a-type-shown-a-control-on-a-page-that-denies-it-is-a-planning-error
  (testing "the control's own page (a region with a door) denies the listed type: exit-2 material, both lines named (pin P3)"
    (let [plan (fixture-plan :expectations (with-allowed @fixture-expectations {"Admin.user-table" #{:admin :guest}}))
          [e :as errors] (:errors plan)]
      (is (= 1 (count errors)))
      (is (= :expectations/control-on-denied-page (:type e)))
      (is (= {:element "Admin.user-table" :region "Admin" :subject :guest} (select-keys e [:element :region :subject])))
      (is (re-find #"control Admin.user-table lists :guest as shown it, but Admin denies :guest \(line " (:message e))
          "both lines named (the override here drops the index, so the page line prints as ?)")
      (is (= "expectations.edn" (get-in e [:def-site :file])))
      (testing "the admin, allowed on Admin, is fine — and its shown check is looked for on Admin"
        (is (= "Admin" (:on-page (by-subject (control-checks plan "Admin.user-table") :admin)))))))
  (testing "a shared region (no door) is exempt: the fixture lists the member on Nav.admin-link though Admin denies it"
    (is (= [] (:errors (fixture-plan))))))

(deftest the-dry-run-plan-keeps-a-subject-types-namespace
  ;; sl-nh14: the dry run's sessions table, like every surface
  (is (= ["  sessions (type · instance · login):"
          "    shop/admin  web       anonymous"
          "    blog/admin  web       anonymous"]
         (plan-view/session-lines [{:subject :shop/admin :interface :web :auth :none}
                                   {:subject :blog/admin :interface :web :auth :none}]))))

;; -----------------------------------------------------------------------------
;; sl-pr19: the gaps known before the run
;; -----------------------------------------------------------------------------

(deftest the-plan-names-every-gap-known-before-the-run-with-the-checks-it-costs
  (let [plan (fixture-plan)
        counted (remove :revisit (:cells plan))
        cost (fn [t] (count (filter #(= t (get-in % [:cell :subject])) counted)))]
    (testing "the fixture: member logs in by costume, bot declares nothing"
      (is (= [{:subject :member :interfaces [:web] :kind :costume :checks (cost :member)}
              {:subject :bot :interfaces [:web] :kind :no-session :checks (cost :bot)}]
             (:gaps plan)))
      (is (= 4 (cost :member)) "the revisit is not counted"))
    (testing "a recipe that acts as a wearing persona is a gap too, named"
      (is (= {:subject :admin :interfaces [:web] :kind :costume-layer :recipe "admin logs in"
              :persona :admin/alicia :wears :alicia-jacket :checks (cost :admin)}
             (some #(when (= :admin (:subject %)) %)
                   (:gaps (fixture-plan :persona-wears [{:type :admin :recipe "admin logs in"
                                                         :persona :admin/alicia :wears :alicia-jacket}]))))))
    (testing "a :wears layer beside a recipe"
      (let [g (update-in @fixture-glossary [:subjects :admin] assoc :wears :member)]
        (is (= {:subject :admin :interfaces [:web] :kind :costume-layer :wears :member :checks (cost :admin)}
               (some #(when (= :admin (:subject %)) %) (:gaps (fixture-plan :glossary g)))))))
    (testing "no gap, no entry"
      (let [g (-> @fixture-glossary
                  (update :subjects dissoc :bot)
                  (assoc-in [:subjects :member :session] {:web {:auth :none}})
                  (update-in [:subjects :member] dissoc :wears))]
        (is (= [] (:gaps (fixture-plan :glossary g))))))))

(deftest every-check-marked-unprovisionable-belongs-to-a-named-type
  ;; sl-lmdi (b): the bounds line, the summary count and the check lines'
  ;; [subject unprovisionable] marker say one thing — here with a :wears
  ;; layer, a costume login and no session in one plan
  (let [g (update-in @fixture-glossary [:subjects :admin] assoc :wears :member)
        plan (fixture-plan :glossary g)
        text (str/join "\n" (plan-view/lines plan))
        marked (set (keep (fn [l] (when (str/includes? l "[subject unprovisionable]")
                                    (second (re-find #"^\s+\S+\s+(\S+)" l))))
                          (str/split-lines text)))
        named (set (map verdict/type-text (get-in plan [:bounds :unprovisionable])))]
    (is (= [:member :admin :bot] (get-in plan [:bounds :unprovisionable])))
    (is (= 3 (get-in plan [:summary :unprovisionable])))
    (is (= named marked) (str "marked " marked " named " named))
    (is (str/includes? text "    subjects unprovisionable: member, admin, bot") text)))

(deftest a-gap-reads-the-same-on-every-surface
  (is (= "3 checks not run: :reviewer wears a costume (:reviewer-jacket); the costume layer arrives in 0.5.9"
         (plan-view/gap-text {:subject :reviewer :kind :costume-layer :wears :reviewer-jacket :checks 3})))
  (is (= "1 check not run: :member logs in by costume (:auth :costume); the costume layer arrives in 0.5.9"
         (plan-view/gap-text {:subject :member :kind :costume :checks 1})))
  (is (= (str "2 checks not run: :admin's login recipe \"admin logs in\" acts as :admin/alicia,"
              " who wears :alicia-jacket; the costume layer arrives in 0.5.9")
         (plan-view/gap-text {:subject :admin :kind :costume-layer :recipe "admin logs in"
                              :persona :admin/alicia :wears :alicia-jacket :checks 2})))
  (is (= (str "4 checks not run: :bot declares no login; give it a :session with an :auth"
              " ({:macro \"…\"}, {:fn ns/login} or :none)")
         (plan-view/gap-text {:subject :bot :kind :no-session :checks 4}))))
