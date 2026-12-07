(ns shiftlefter.svo.validate-test
  (:require [clojure.test :refer [deftest is testing use-fixtures]]
            [clojure.string :as str]
            [babashka.fs :as fs]
            [shiftlefter.intent.state :as intent-state]
            [shiftlefter.stepdefs.browser]
            [shiftlefter.stepengine.registry :as registry]
            [shiftlefter.svo.glossary :as glossary]
            [shiftlefter.svo.validate :as validate]))

;; Other test files (e.g. registry_test) clear the registry between
;; tests. The regression test below needs browser.clj's defsteps actually
;; registered, so we clear and reload that ns once before any test in
;; this file. Clear-then-reload matches the pattern in stepdefs/browser_test.clj
;; and avoids :stepdef/duplicate when the registry already holds these
;; stepdefs from an earlier-loaded test ns (top-level :require above).
(use-fixtures :once
  (fn [f]
    (registry/clear-registry!)
    (require '[shiftlefter.stepdefs.browser] :reload)
    (f)))

;; -----------------------------------------------------------------------------
;; Test Fixtures
;; -----------------------------------------------------------------------------

(def test-glossary
  "Test glossary with subjects and verbs."
  {:subjects {:alice {:desc "Standard customer"}
              :admin {:desc "Administrator"}
              :guest {:desc "Guest user"}}
   :verbs {:web {:click {:desc "Click element"}
                 :fill {:desc "Fill input"}
                 :see {:desc "Assert visible"}
                 :navigate {:desc "Navigate to URL"}}
           :api {:get {:desc "GET request"}
                 :post {:desc "POST request"}}}})

(def test-interfaces
  "Test interface configuration."
  {:web {:type :web :adapter :etaoin}
   :api {:type :api :adapter :http-kit}
   :mobile {:type :web :adapter :appium}})

;; -----------------------------------------------------------------------------
;; Valid SVO Tests
;; -----------------------------------------------------------------------------

(deftest validate-svo-valid-test
  (testing "Valid SVO returns {:valid? true}"
    (let [result (validate/validate-svo
                  test-glossary
                  test-interfaces
                  {:subject :alice :verb :click :object "button" :interface :web})]
      (is (true? (:valid? result)))
      (is (empty? (:issues result)))))

  (testing "Valid SVO with different interface"
    (let [result (validate/validate-svo
                  test-glossary
                  test-interfaces
                  {:subject :admin :verb :get :object "/api/users" :interface :api})]
      (is (true? (:valid? result)))
      (is (empty? (:issues result)))))

  (testing "Valid SVO with nil object"
    (let [result (validate/validate-svo
                  test-glossary
                  test-interfaces
                  {:subject :guest :verb :see :object nil :interface :web})]
      (is (true? (:valid? result))))))

;; -----------------------------------------------------------------------------
;; Unknown Subject Tests
;; -----------------------------------------------------------------------------

(deftest validate-svo-unknown-subject-test
  (testing "Unknown subject returns issue"
    (let [result (validate/validate-svo
                  test-glossary
                  test-interfaces
                  {:subject :bob :verb :click :object "x" :interface :web})]
      (is (false? (:valid? result)))
      (is (= 1 (count (:issues result))))
      (let [issue (first (:issues result))]
        (is (= :svo/unknown-subject (:type issue)))
        (is (= :bob (:subject issue)))
        (is (= #{:alice :admin :guest} (set (:known issue)))))))

  (testing "Typo in subject suggests correction"
    (let [result (validate/validate-svo
                  test-glossary
                  test-interfaces
                  {:subject :alcie :verb :click :object "x" :interface :web})]
      (is (false? (:valid? result)))
      (let [issue (first (:issues result))]
        (is (= :svo/unknown-subject (:type issue)))
        (is (= :alcie (:subject issue)))
        (is (= :alice (:suggestion issue)))))))

;; -----------------------------------------------------------------------------
;; Unknown Verb Tests
;; -----------------------------------------------------------------------------

(deftest validate-svo-unknown-verb-test
  (testing "Unknown verb returns issue"
    (let [result (validate/validate-svo
                  test-glossary
                  test-interfaces
                  {:subject :alice :verb :smash :object "x" :interface :web})]
      (is (false? (:valid? result)))
      (is (= 1 (count (:issues result))))
      (let [issue (first (:issues result))]
        (is (= :svo/unknown-verb (:type issue)))
        (is (= :smash (:verb issue)))
        (is (= :web (:interface-type issue)))
        (is (= #{:click :fill :see :navigate} (set (:known issue)))))))

  (testing "Wrong verb for interface type"
    ;; :click is a web verb, not an api verb
    (let [result (validate/validate-svo
                  test-glossary
                  test-interfaces
                  {:subject :alice :verb :click :object "x" :interface :api})]
      (is (false? (:valid? result)))
      (let [issue (first (:issues result))]
        (is (= :svo/unknown-verb (:type issue)))
        (is (= :api (:interface-type issue)))))))

;; -----------------------------------------------------------------------------
;; Unknown Interface Tests
;; -----------------------------------------------------------------------------

(deftest validate-svo-unknown-interface-test
  (testing "Unknown interface returns issue"
    (let [result (validate/validate-svo
                  test-glossary
                  test-interfaces
                  {:subject :alice :verb :click :object "x" :interface :sms})]
      (is (false? (:valid? result)))
      ;; Should have unknown-interface issue
      (let [iface-issues (filter #(= :svo/unknown-interface (:type %)) (:issues result))]
        (is (= 1 (count iface-issues)))
        (let [issue (first iface-issues)]
          (is (= :sms (:interface issue)))
          (is (= #{:web :api :mobile} (set (:known issue))))))))

  (testing "Typo in interface suggests correction"
    (let [result (validate/validate-svo
                  test-glossary
                  test-interfaces
                  {:subject :alice :verb :click :object "x" :interface :wbe})
          issue (first (filter #(= :svo/unknown-interface (:type %)) (:issues result)))]
      (is (= :wbe (:interface issue)))
      (is (= :web (:suggestion issue))))))

;; -----------------------------------------------------------------------------
;; Multiple Issues Tests
;; -----------------------------------------------------------------------------

(deftest validate-svo-multiple-issues-test
  (testing "Multiple issues returned together"
    (let [result (validate/validate-svo
                  test-glossary
                  test-interfaces
                  {:subject :bob :verb :smash :object "x" :interface :sms})]
      (is (false? (:valid? result)))
      ;; Should have 3 issues: unknown subject, verb validation skipped (unknown interface), unknown interface
      (is (>= (count (:issues result)) 2))
      (let [types (set (map :type (:issues result)))]
        (is (contains? types :svo/unknown-subject))
        (is (contains? types :svo/unknown-interface))))))

;; -----------------------------------------------------------------------------
;; Edge Cases
;; -----------------------------------------------------------------------------

(deftest validate-svo-edge-cases-test
  (testing "Nil subject emits missing-subject"
    (let [result (validate/validate-svo
                  test-glossary
                  test-interfaces
                  {:subject nil :verb :click :object "x" :interface :web})]
      (is (false? (:valid? result)))
      (is (= :svo/missing-subject (-> result :issues first :type)))))

  (testing "Nil verb skips verb validation"
    (let [result (validate/validate-svo
                  test-glossary
                  test-interfaces
                  {:subject :alice :verb nil :object "x" :interface :web})]
      (is (true? (:valid? result)))))

  (testing "Nil interface skips interface validation"
    (let [result (validate/validate-svo
                  test-glossary
                  test-interfaces
                  {:subject :alice :verb :click :object "x" :interface nil})]
      (is (true? (:valid? result)))))

  (testing "Empty glossary subjects returns unknown"
    (let [empty-glossary {:subjects {} :verbs {:web {:click {}}}}
          result (validate/validate-svo
                  empty-glossary
                  test-interfaces
                  {:subject :anyone :verb :click :object "x" :interface :web})]
      (is (false? (:valid? result)))
      (is (= :svo/unknown-subject (-> result :issues first :type))))))

;; -----------------------------------------------------------------------------
;; valid? Helper Tests
;; -----------------------------------------------------------------------------

(deftest valid?-test
  (testing "valid? returns boolean"
    (is (true? (validate/valid? test-glossary test-interfaces
                                {:subject :alice :verb :click :object "x" :interface :web})))
    (is (false? (validate/valid? test-glossary test-interfaces
                                 {:subject :bob :verb :click :object "x" :interface :web})))))

;; -----------------------------------------------------------------------------
;; Task 3.0.5 Acceptance Criteria
;; -----------------------------------------------------------------------------

(deftest acceptance-valid-svo-test
  (testing "Task 3.0.5 AC: valid SVO"
    (let [result (validate/validate-svo
                  test-glossary
                  test-interfaces
                  {:subject :alice :verb :click :object "x" :interface :web})]
      (is (true? (:valid? result)))
      (is (= [] (:issues result))))))

(deftest acceptance-unknown-subject-test
  (testing "Task 3.0.5 AC: unknown subject with suggestion"
    (let [result (validate/validate-svo
                  test-glossary
                  test-interfaces
                  {:subject :alcie :verb :click :object "x" :interface :web})]
      (is (false? (:valid? result)))
      (let [issue (first (:issues result))]
        (is (= :svo/unknown-subject (:type issue)))
        (is (= :alcie (:subject issue)))
        (is (contains? (set (:known issue)) :alice))
        (is (= :alice (:suggestion issue)))))))

(deftest acceptance-unknown-verb-test
  (testing "Task 3.0.5 AC: unknown verb"
    (let [result (validate/validate-svo
                  test-glossary
                  test-interfaces
                  {:subject :alice :verb :smash :object "x" :interface :web})]
      (is (false? (:valid? result)))
      (let [issue (first (:issues result))]
        (is (= :svo/unknown-verb (:type issue)))
        (is (= :smash (:verb issue)))
        (is (= :web (:interface-type issue)))
        (is (contains? (set (:known issue)) :click))))))

;; -----------------------------------------------------------------------------
;; Error Message Formatting Tests (Task 3.0.13)
;; -----------------------------------------------------------------------------

(deftest format-unknown-subject-test
  (testing "Task 3.0.13 AC: format unknown subject"
    (let [issue {:type :svo/unknown-subject
                 :subject :alcie
                 :known [:alice :admin :guest]
                 :suggestion :alice
                 :location {:step-text "When Alcie clicks the button"
                            :uri "features/login.feature"
                            :line 12}}
          formatted (validate/format-unknown-subject issue)]
      (is (str/includes? formatted "Unknown subject :alcie"))
      (is (str/includes? formatted "When Alcie clicks the button"))
      (is (str/includes? formatted "features/login.feature:12"))
      (is (str/includes? formatted "Known subjects:"))
      (is (str/includes? formatted ":alice"))
      (is (str/includes? formatted "Did you mean: :alice?"))))

  (testing "format unknown subject without location"
    (let [issue {:type :svo/unknown-subject
                 :subject :bob
                 :known [:alice :admin]
                 :suggestion nil}
          formatted (validate/format-unknown-subject issue)]
      (is (str/includes? formatted "Unknown subject :bob"))
      (is (not (str/includes? formatted "Did you mean"))))))

(deftest format-unknown-verb-test
  (testing "Task 3.0.13 AC: format unknown verb"
    (let [issue {:type :svo/unknown-verb
                 :verb :smash
                 :interface-type :web
                 :interface-name :web
                 :known [:click :fill :see :navigate :submit]
                 :suggestion nil
                 :location {:step-text "When Alice smashes the button"
                            :uri "features/login.feature"
                            :line 15}}
          formatted (validate/format-unknown-verb issue)]
      (is (str/includes? formatted "Unknown verb :smash"))
      (is (str/includes? formatted "When Alice smashes the button"))
      (is (str/includes? formatted "Interface :web"))
      (is (str/includes? formatted "Known verbs for :web:"))
      (is (str/includes? formatted ":click")))))

(deftest format-unknown-interface-test
  (testing "Task 3.0.13 AC: format unknown interface"
    (let [issue {:type :svo/unknown-interface
                 :interface :foobar
                 :known [:web :api]
                 :suggestion nil
                 :location {:step-text "When Alice clicks the button"
                            :uri "features/login.feature"
                            :line 18}}
          formatted (validate/format-unknown-interface issue)]
      (is (str/includes? formatted "Unknown interface :foobar"))
      (is (str/includes? formatted "Configured interfaces:"))
      (is (str/includes? formatted ":web"))
      (is (str/includes? formatted "Add to shiftlefter.edn:")))))

(deftest format-provisioning-failed-test
  (testing "Task 3.0.13 AC: format provisioning failure"
    (let [issue {:type :svo/provisioning-failed
                 :interface :web
                 :adapter :etaoin
                 :adapter-error "Browser not installed"
                 :known [:web :api]
                 :location {:step-text "When Alice clicks login"
                            :uri "features/login.feature"
                            :line 10}}
          formatted (validate/format-provisioning-failed issue)]
      (is (str/includes? formatted "Provisioning failed for interface :web"))
      (is (str/includes? formatted "Adapter :etaoin error: Browser not installed"))
      (is (str/includes? formatted "Configured interfaces:")))))

(deftest format-svo-issue-dispatch-test
  (testing "format-svo-issue dispatches correctly"
    (is (str/includes?
         (validate/format-svo-issue {:type :svo/unknown-subject :subject :x :known []})
         "Unknown subject"))
    (is (str/includes?
         (validate/format-svo-issue {:type :svo/unknown-verb :verb :x :known []})
         "Unknown verb"))
    (is (str/includes?
         (validate/format-svo-issue {:type :svo/unknown-interface :interface :x :known []})
         "Unknown interface"))
    (is (str/includes?
         (validate/format-svo-issue {:type :svo/provisioning-failed :interface :x})
         "Provisioning failed"))
    ;; Unknown type falls back
    (is (str/includes?
         (validate/format-svo-issue {:type :svo/unknown-type :foo :bar})
         "SVO issue:"))))

;; -----------------------------------------------------------------------------
;; Object Enforcement Tests (GP.001g)
;; -----------------------------------------------------------------------------

(deftest object-enforcement-off-test
  (testing "Object enforcement :off does not validate objects"
    ;; With :off, even invalid intent refs pass
    (let [result (validate/validate-svo
                  test-glossary
                  test-interfaces
                  {:subject :alice :verb :click :object "InvalidRef" :interface :web}
                  {:unknown-object :off})]
      (is (true? (:valid? result)))
      (is (empty? (:issues result))))))

(deftest object-enforcement-warn-raw-locator-test
  (testing "Object enforcement :warn allows raw locators"
    (let [result (validate/validate-svo
                  test-glossary
                  test-interfaces
                  {:subject :alice :verb :click :object "{:css \"#submit\"}" :interface :web}
                  {:unknown-object :warn})]
      ;; Raw locators are allowed in :warn mode
      (is (true? (:valid? result)))
      (is (empty? (:issues result))))))

(deftest object-enforcement-strict-raw-locator-test
  (testing "The :raw-locator level rejects raw locators (sl-u2r0: its own
            kind, independent of :unknown-object — :strict still reads as
            :error)"
    (let [result (validate/validate-svo
                  test-glossary
                  test-interfaces
                  {:subject :alice :verb :click :object "{:css \"#submit\"}" :interface :web}
                  {:unknown-object :warn :raw-locator :strict})]
      (is (false? (:valid? result)))
      (let [issue (first (:issues result))]
        (is (= :svo/raw-locator-disallowed (:type issue)))
        (is (= "{:css \"#submit\"}" (:object issue))))))
  (testing ":unknown-object :error alone no longer touches raw locators —
            the :raw-locator key decides (default :off without intents)"
    (let [result (validate/validate-svo
                  test-glossary
                  test-interfaces
                  {:subject :alice :verb :click :object "{:css \"#submit\"}" :interface :web}
                  {:unknown-object :error})]
      (is (true? (:valid? result))))))

(deftest object-enforcement-warn-unknown-intent-test
  (testing "Object enforcement :warn flags unknown intent reference"
    ;; This will try to resolve Login.unknown which doesn't exist
    ;; Since intents aren't loaded in test context, this should handle gracefully
    (let [result (validate/validate-svo
                  test-glossary
                  test-interfaces
                  {:subject :alice :verb :click :object "Login.unknown" :interface :web}
                  {:unknown-object :warn})]
      ;; Intent resolution may fail if intents not loaded, or may find no intent
      ;; Either way, it should not crash
      (is (boolean? (:valid? result))))))

(deftest object-enforcement-strict-invalid-syntax-test
  (testing "Object enforcement :strict rejects invalid intent syntax"
    (let [result (validate/validate-svo
                  test-glossary
                  test-interfaces
                  {:subject :alice :verb :click :object "login.submit" :interface :web}
                  {:unknown-object :strict})]
      ;; lowercase intent name is invalid syntax
      (is (false? (:valid? result)))
      (let [issue (first (:issues result))]
        (is (= :svo/unknown-object (:type issue)))
        (is (= "login.submit" (:object issue)))))))

;; sl-femd: :error is the canonical blocking level; :strict is a deprecated
;; alias with identical behavior. Both halves pinned pairwise.

(deftest object-enforcement-error-equals-strict-test
  (testing ":error rejects raw locators exactly like :strict (on the
            :raw-locator kind, sl-u2r0)"
    (let [run #(validate/validate-svo
                test-glossary
                test-interfaces
                {:subject :alice :verb :click :object "{:css \"#submit\"}" :interface :web}
                {:raw-locator %})
          error-result (run :error)
          strict-result (run :strict)]
      (is (false? (:valid? error-result)))
      (is (= :svo/raw-locator-disallowed (:type (first (:issues error-result)))))
      (is (= (mapv :type (:issues strict-result))
             (mapv :type (:issues error-result))))))
  (testing ":error rejects invalid intent syntax exactly like :strict"
    (let [run #(validate/validate-svo
                test-glossary
                test-interfaces
                {:subject :alice :verb :click :object "login.submit" :interface :web}
                {:unknown-object %})
          error-result (run :error)
          strict-result (run :strict)]
      (is (false? (:valid? error-result)))
      (is (= :svo/unknown-object (:type (first (:issues error-result)))))
      (is (= (mapv :type (:issues strict-result))
             (mapv :type (:issues error-result)))))))

;; -----------------------------------------------------------------------------
;; Object Kind: :location slots accept literal URLs — sl-rlxa
;; -----------------------------------------------------------------------------

(def ^:private location-glossary
  "Glossary mirroring the framework verbs-web.edn location frames: navigate
   and the region assertion (:be/:at) accept named-location refs (sl-3jr4 /
   sl-q81m); the exactly assertion (:be/:at-exactly) is literal-only;
   :click stays intent-only."
  {:subjects {:alice {:desc "Standard customer"}}
   :verbs {:web {:click    {:desc "Click element"
                            :frames {:default {:args [] :pattern "S clicks O"}}}
                 :navigate {:desc "Navigate to URL"
                            :frames {:to {:args [] :pattern "S navigates to O"
                                          :object-kind :location
                                          :location-refs? true}}}
                 :be       {:desc "Assert state"
                            :frames {:at {:args [] :pattern "S is on O"
                                          :object-kind :location
                                          :location-refs? true}
                                     :at-exactly {:args []
                                                  :pattern "S is on exactly O"
                                                  :object-kind :location}}}}}})

(deftest object-kind-location-url-literal-test
  (testing "URL literal in a :location slot passes under :strict (sl-rlxa)"
    (doseq [svo [{:subject :alice :verb :navigate :frame :to
                  :object "http://localhost:9090/login" :interface :web}
                 {:subject :alice :verb :be :frame :at
                  :object "http://localhost:9090/dashboard" :interface :web}]]
      (let [result (validate/validate-svo location-glossary test-interfaces
                                          svo {:unknown-object :strict})]
        (is (true? (:valid? result))
            (str "URL literal must not trip :unknown-object for " (:verb svo)))
        (is (empty? (:issues result))))))

  (testing "URL literal in a :location slot passes under :warn"
    (let [result (validate/validate-svo
                  location-glossary test-interfaces
                  {:subject :alice :verb :navigate :frame :to
                   :object "https://example.com/a/b?q=1" :interface :web}
                  {:unknown-object :warn})]
      (is (true? (:valid? result))))))

(deftest object-kind-intent-slot-still-strict-test
  (testing "intent-only slot still rejects invalid refs under :strict"
    (let [result (validate/validate-svo
                  location-glossary test-interfaces
                  {:subject :alice :verb :click :frame :default
                   :object "login.submit" :interface :web}
                  {:unknown-object :strict})]
      (is (false? (:valid? result)))
      (is (= :svo/unknown-object (:type (first (:issues result)))))))

  (testing "SVO without :frame (legacy stepdef) keeps intent validation"
    (let [result (validate/validate-svo
                  location-glossary test-interfaces
                  {:subject :alice :verb :click
                   :object "login.submit" :interface :web}
                  {:unknown-object :strict})]
      (is (false? (:valid? result))))))

(deftest format-unknown-object-test
  (testing "Format unknown object issue"
    (let [issue {:type :svo/unknown-object
                 :object "Login.unknown"
                 :interface :web
                 :message "Element 'unknown' not found in intent 'Login'"
                 :location {:step-text "When :alice clicks Login.unknown"
                            :uri "features/login.feature"
                            :line 15}}
          formatted (validate/format-unknown-object issue)]
      (is (str/includes? formatted "Unknown object 'Login.unknown'"))
      (is (str/includes? formatted "When :alice clicks Login.unknown"))
      (is (str/includes? formatted "features/login.feature:15"))
      (is (str/includes? formatted "Element 'unknown' not found")))))

(deftest format-raw-locator-disallowed-test
  (testing "Format raw locator disallowed issue"
    (let [issue {:type :svo/raw-locator-disallowed
                 :object "{:css \"#submit\"}"
                 :message "Raw locators are not allowed in strict mode."
                 :location {:step-text "When :alice clicks {:css \"#submit\"}"
                            :uri "features/login.feature"
                            :line 20}}
          formatted (validate/format-raw-locator-disallowed issue)]
      (is (str/includes? formatted "Raw locator '{:css \"#submit\"}'"))
      (is (str/includes? formatted "When :alice clicks {:css"))
      (is (str/includes? formatted "features/login.feature:20"))
      (is (str/includes? formatted "Login.submit or Checkout.pay-button")))))

;; -----------------------------------------------------------------------------
;; Tier 2: validate-stepdefs-against-glossary — sl-hse
;; -----------------------------------------------------------------------------

(def ^:private tier2-glossary
  "Minimal glossary for Tier 2 unit tests."
  {:subjects {}
   :verbs {:web {:click {:desc "Click"
                         :frames {:default {:args [] :pattern "S clicks O"}}}
                 :fill  {:desc "Fill"
                         :frames {:with {:args [:value]
                                         :pattern "S fills O with VALUE"}}}
                 :see   {:desc "See"
                         :frames {:visible   {:args []
                                              :pattern "S sees O"}
                                  :attribute {:args [:attribute :value]
                                              :pattern "S sees O with ATTRIBUTE = VALUE"}}}}}})

(def ^:private tier2-interfaces
  "name==type interfaces map — the regression pin that the sl-sfb1
   name→type resolution leaves the common case unchanged."
  {:web {:type :web :adapter :etaoin}})

(defn- mk-stepdef
  "Build a fake stepdef map with the given metadata."
  ([metadata]
   (mk-stepdef metadata "step.clj" 42))
  ([metadata file line]
   {:stepdef/id (str "sd-" (hash metadata))
    :pattern    #"x"
    :pattern-src "x"
    :source     {:ns 'test :file file :line line}
    :arity      1
    :fn         (fn [_] nil)
    :metadata   metadata}))

(deftest validate-stepdefs-no-issues-on-clean-stepdefs
  (testing "valid stepdefs produce no issues"
    (let [stepdefs [(mk-stepdef {:interface :web
                                 :svo {:subject :$1 :verb :click
                                       :frame :default :object :$2}})
                    (mk-stepdef {:interface :web
                                 :svo {:subject :$1 :verb :fill
                                       :frame :with :object :$2
                                       :args {:value :$3}}})]
          issues (validate/validate-stepdefs-against-glossary stepdefs tier2-glossary tier2-interfaces)]
      (is (empty? issues)))))

(deftest validate-stepdefs-skips-non-svo
  (testing "stepdefs without :svo or :interface are skipped"
    (let [stepdefs [(mk-stepdef nil)
                    (mk-stepdef {:interface :web})  ; no :svo
                    (mk-stepdef {:svo {:subject :$1 :verb :foo :frame :bar}})]
          issues (validate/validate-stepdefs-against-glossary stepdefs tier2-glossary tier2-interfaces)]
      (is (empty? issues)))))

(deftest validate-stepdefs-skips-interface-not-in-glossary
  (testing "stepdefs with an interface absent from the glossary are skipped"
    ;; :sms isn't in tier2-glossary; this stepdef is therefore not checked.
    (let [stepdefs [(mk-stepdef {:interface :sms
                                 :svo {:subject :$1 :verb :anything
                                       :frame :anyframe}})]
          issues (validate/validate-stepdefs-against-glossary stepdefs tier2-glossary tier2-interfaces)]
      (is (empty? issues)))))

(deftest validate-stepdefs-detects-unknown-verb
  (testing "unknown verb on a known interface produces an issue"
    (let [stepdefs [(mk-stepdef {:interface :web
                                 :svo {:subject :$1 :verb :swipe-left
                                       :frame :default :object :$2}}
                                "myproject.clj" 17)]
          issues (validate/validate-stepdefs-against-glossary stepdefs tier2-glossary tier2-interfaces)]
      (is (= 1 (count issues)))
      (let [issue (first issues)]
        (is (= :stepdef/unknown-verb (:type issue)))
        (is (= :swipe-left (:verb issue)))
        (is (= :web (:interface issue)))
        (is (re-find #"unknown verb :swipe-left on interface :web" (:message issue)))
        (is (re-find #"myproject\.clj:17" (:message issue))
            "source location is in the message")
        (is (some #{:click :fill :see} (:known-verbs issue))
            "candidate verbs are listed for did-you-mean tooling")))))

(deftest validate-stepdefs-detects-unknown-frame
  (testing "unknown frame on a known verb produces an issue with candidate frames"
    (let [stepdefs [(mk-stepdef {:interface :web
                                 :svo {:subject :$1 :verb :see
                                       :frame :bonkers :object :$2}})]
          issues (validate/validate-stepdefs-against-glossary stepdefs tier2-glossary tier2-interfaces)]
      (is (= 1 (count issues)))
      (let [issue (first issues)]
        (is (= :stepdef/unknown-frame (:type issue)))
        (is (= :bonkers (:frame issue)))
        (is (re-find #"unknown frame :bonkers" (:message issue)))
        (is (= [:attribute :visible] (:known-frames issue))
            "known frames are sorted")))))

(deftest validate-stepdefs-detects-args-mismatch
  (testing "args keyset mismatch surfaces missing and extra keys"
    (let [;; :fill/:with expects [:value]; this stepdef provides {:val :$3} (typo).
          stepdefs [(mk-stepdef {:interface :web
                                 :svo {:subject :$1 :verb :fill :frame :with
                                       :object :$2 :args {:val :$3}}})]
          issues (validate/validate-stepdefs-against-glossary stepdefs tier2-glossary tier2-interfaces)]
      (is (= 1 (count issues)))
      (let [issue (first issues)]
        (is (= :stepdef/args-mismatch (:type issue)))
        (is (= [:value] (:expected-args issue)))
        (is (= [:val] (:provided-args issue)))
        (is (= [:value] (:missing-args issue)))
        (is (= [:val] (:extra-args issue)))
        (is (re-find #"missing: :value" (:message issue)))
        (is (re-find #"unexpected: :val" (:message issue)))))))

(deftest validate-stepdefs-detects-missing-frame
  (testing "stepdef :svo without :frame is flagged (defensive — Tier 1 catches first)"
    (let [stepdefs [(mk-stepdef {:interface :web
                                 :svo {:subject :$1 :verb :click :object :$2}})]
          issues (validate/validate-stepdefs-against-glossary stepdefs tier2-glossary tier2-interfaces)]
      (is (= 1 (count issues)))
      (is (= :stepdef/missing-frame (-> issues first :type))))))

(deftest validate-stepdefs-multi-arg-frame-passes
  (testing "multi-arg frame with all keys present: no issue"
    (let [stepdefs [(mk-stepdef {:interface :web
                                 :svo {:subject :$1 :verb :see :frame :attribute
                                       :object :$2
                                       :args {:attribute :$3 :value :$4}}})]
          issues (validate/validate-stepdefs-against-glossary stepdefs tier2-glossary tier2-interfaces)]
      (is (empty? issues)))))

;; --- sl-s2oa: stepdef :interface metadata IS the interface TYPE -------------
;; (supersedes sl-sfb1's name→type resolution here: instance names now live
;; in the [name] step annotation, never in stepdef metadata)

(deftest validate-stepdefs-type-metadata-checked-in-renamed-config
  (testing "REPRO (s2oa shape): shipped-style :interface :web metadata is
            checked directly against the TYPE-keyed glossary, regardless of
            what the config names its instances"
    (let [interfaces {:storefront {:type :web :adapter :etaoin}}
          stepdefs [(mk-stepdef {:interface :web
                                 :svo {:subject :$1 :verb :swipe-left
                                       :frame :default :object :$2}})]
          issues (validate/validate-stepdefs-against-glossary
                  stepdefs tier2-glossary interfaces)]
      (is (= 1 (count issues)))
      (let [issue (first issues)]
        (is (= :stepdef/unknown-verb (:type issue)))
        (is (= :web (:interface issue)))
        (is (= :web (:interface-type issue))
            ":interface and :interface-type coincide under s2oa")))))

(deftest validate-stepdefs-clean-type-stepdef-passes-renamed-config
  (testing "a VALID type-declaring stepdef passes in a renamed-instance config"
    (let [interfaces {:storefront {:type :web :adapter :etaoin}}
          stepdefs [(mk-stepdef {:interface :web
                                 :svo {:subject :$1 :verb :click
                                       :frame :default :object :$2}})]
          issues (validate/validate-stepdefs-against-glossary
                  stepdefs tier2-glossary interfaces)]
      (is (empty? issues)))))

(deftest validate-stepdefs-instance-name-metadata-skips-tier2
  (testing "MIGRATION PIN: a pre-s2oa stepdef still pinning a config instance
            NAME (:storefront) has no glossary of that TYPE — tier-2 skips it
            (nothing to check against); suite-lint's
            :stepdef/undefined-interface is the migration signal"
    (let [interfaces {:storefront {:type :web :adapter :etaoin}}
          stepdefs [(mk-stepdef {:interface :storefront
                                 :svo {:subject :$1 :verb :swipe-left
                                       :frame :default :object :$2}})]
          issues (validate/validate-stepdefs-against-glossary
                  stepdefs tier2-glossary interfaces)]
      (is (empty? issues)))))

(deftest validate-stepdefs-unloaded-type-still-skipped
  (testing "SKIP PIN: a configured custom type with no loaded glossary is
            still skipped — nothing to check against"
    (let [interfaces {:api-main {:type :api :adapter :http}}
          stepdefs [(mk-stepdef {:interface :api-main
                                 :svo {:subject :$1 :verb :get
                                       :frame :default :object :$2}})]
          issues (validate/validate-stepdefs-against-glossary
                  stepdefs tier2-glossary interfaces)]
      (is (empty? issues)))))

(deftest validate-stepdefs-real-browser-stepdefs-pass-real-default-glossary
  (testing "every :web stepdef in browser.clj conforms to the framework default glossary"
    ;; Regression: after the sl-hse migration, every browser.clj defstep
    ;; carries :frame and the :args expected by its frame. This catches
    ;; future drift if anyone adds a step without updating the glossary
    ;; (or vice versa).
    (let [defaults  (glossary/load-default-glossaries)
          stepdefs  (filter #(= :web (-> % :metadata :interface))
                            (registry/all-stepdefs))
          issues    (validate/validate-stepdefs-against-glossary
                     stepdefs defaults tier2-interfaces)]
      (is (pos? (count stepdefs))
          "browser.clj should have registered :web stepdefs")
      (is (empty? issues)
          (str "Tier 2 issues against default glossary: "
               (mapv :message issues))))))

;; -----------------------------------------------------------------------------
;; Object validation — nested (multi-segment) intent references (sl-tl9)
;; -----------------------------------------------------------------------------
;;
;; validate-object pulls intents from the global intent-state. We populate that
;; cache from a temp dir (get-intents with no args returns the cached value once
;; loaded), then validate nested object refs statically — no browser involved.

(defn- with-nested-intents
  "Load a Bookmarks+Tweet schema into intent-state, run `f`, then clear."
  [f]
  (let [dir (fs/create-temp-dir {:prefix "svo-nested-"})]
    (try
      (spit (fs/file dir "bookmarks.edn")
            (pr-str {:intent "Bookmarks"
                     :root {:web {:css "[aria-label^='Timeline: Bookmarks']"}}
                     :collections {:tweet {:intent "Tweet" :cardinality :many}}
                     :elements {:title {:bindings {:web {:css "h2"}}}}}))
      (spit (fs/file dir "tweet.edn")
            (pr-str {:intent "Tweet"
                     :root {:web {:css "article[data-testid='tweet']"}}
                     :elements {:author {:bindings {:web {:css "[data-testid='User-Name']"}}}}
                     :collections {:quoted {:intent "Tweet" :optional true}}}))
      (intent-state/reload-intents! (str dir))
      (f)
      (finally
        (intent-state/clear-intents!)
        (fs/delete-tree dir)))))

(deftest validate-object-accepts-valid-nested-ref
  (with-nested-intents
    (fn []
      (testing "A structurally valid nested ref passes strict object validation"
        (let [result (validate/validate-svo
                      test-glossary test-interfaces
                      {:subject :alice :verb :click
                       :object "Bookmarks.tweet[2].quoted.author" :interface :web}
                      {:unknown-object :strict})]
          (is (empty? (filter #(= :svo/unknown-object (:type %)) (:issues result)))
              "the nested path walks cleanly: tweet -> quoted -> author"))))))

(deftest validate-object-rejects-unknown-segment
  (with-nested-intents
    (fn []
      (testing "An unknown mid-path segment is :svo/unknown-object naming the segment"
        (let [result (validate/validate-svo
                      test-glossary test-interfaces
                      {:subject :alice :verb :click
                       :object "Bookmarks.tweet[2].bogus.author" :interface :web}
                      {:unknown-object :strict})
              issue (first (filter #(= :svo/unknown-object (:type %)) (:issues result)))]
          (is (some? issue) "unknown segment should be flagged")
          (is (str/includes? (:message issue) "bogus")
              "the message names the offending segment"))))))

;; -----------------------------------------------------------------------------
;; Named-location refs in :location-refs? slots (sl-3jr4)
;; -----------------------------------------------------------------------------
;;
;; The navigate frame accepts bare PascalCase intent refs resolved via the
;; intent's :location; the be-at frame does NOT (carved out to sl-q81m) and
;; keeps the rlxa skip-everything behavior.

(defn- with-location-intents
  "Load a located Feed + unlocated ProductCard into intent-state, run `f`, clear."
  [f]
  (let [dir (fs/create-temp-dir {:prefix "svo-location-"})]
    (try
      (spit (fs/file dir "feed.edn")
            (pr-str {:intent "Feed"
                     :location {:web {:path "/feed"}}
                     :elements {:title {:bindings {:web {:css "h1"}}}}}))
      (spit (fs/file dir "card.edn")
            (pr-str {:intent "ProductCard"
                     :elements {:price {:bindings {:web {:css ".price"}}}}}))
      (intent-state/reload-intents! (str dir))
      (f)
      (finally
        (intent-state/clear-intents!)
        (fs/delete-tree dir)))))

(defn- with-parametric-intents
  "sl-ltlf: load a located Article at /article/:slug into intent-state, run `f`, clear."
  [f]
  (let [dir (fs/create-temp-dir {:prefix "svo-parametric-"})]
    (try
      (spit (fs/file dir "article.edn")
            (pr-str {:intent "Article"
                     :location {:web {:path "/article/:slug"}}
                     :elements {:title {:bindings {:web {:css "h1"}}}}}))
      (intent-state/reload-intents! (str dir))
      (f)
      (finally
        (intent-state/clear-intents!)
        (fs/delete-tree dir)))))

(deftest parametric-location-ref-in-navigate-slot-is-a-planning-error
  (with-parametric-intents
    (fn []
      (testing "sl-ltlf: navigating to a parametric region has nothing to fill the parameter —
                an :error carrying the intent's def-site, under any :unknown-object level"
        (let [result (validate/validate-svo
                      location-glossary test-interfaces
                      {:subject :alice :verb :navigate :frame :to
                       :object "Article" :interface :web}
                      {:unknown-object :warn})
              issue (first (:issues result))]
          (is (false? (:valid? result)))
          (is (= 1 (count (:issues result))))
          (is (= :svo/unfilled-location-params (:type issue)))
          (is (= :error (:severity issue)) "no leniency knob: tomorrow's glossary cannot fill a parameter")
          (is (= [:slug] (:params issue)))
          (is (= "/article/:slug" (:location-path issue)))
          (is (str/includes? (:message issue) "has parameter :slug that nothing fills"))
          (is (str/includes? (:message issue) "by affordance"))
          (is (str/includes? (:message issue) "'should be on Article'"))
          (is (str/ends-with? (str (get-in issue [:def-site :file])) "article.edn") "def-site: the intent's file")
          (is (nil? (:suggestion issue)) "no did-you-mean — the intent is right, the frame is not")
          (let [line (validate/format-svo-issue issue)]
            (is (str/starts-with? line (:message issue)) "the console line is the message…")
            (is (str/includes? line "Declared at:") "…with the intent's def-site, never the raw map")
            (is (not (str/includes? line "SVO issue: {"))))))
      (testing "the region assertion (:be :at) on the same ref is clean — region-match reads the pattern"
        (let [result (validate/validate-svo
                      location-glossary test-interfaces
                      {:subject :alice :verb :be :frame :at
                       :object "Article" :interface :web}
                      {:unknown-object :strict})]
          (is (true? (:valid? result)))
          (is (empty? (:issues result)))))
      (testing "sl-v3ef (Chair 11-20, a deliberate change of this pin): :unknown-object :off
                declines every OTHER ref service, but not this one — no leniency knob"
        (is (false? (:valid? (validate/validate-svo
                              location-glossary test-interfaces
                              {:subject :alice :verb :navigate :frame :to
                               :object "Article" :interface :web}
                              {:unknown-object :off}))))))))

(deftest location-ref-valid-in-navigate-slot
  (with-location-intents
    (fn []
      (testing "A valid named-location ref passes under :strict (AC 3)"
        (let [result (validate/validate-svo
                      location-glossary test-interfaces
                      {:subject :alice :verb :navigate :frame :to
                       :object "Feed" :interface :web}
                      {:unknown-object :strict})]
          (is (true? (:valid? result)))
          (is (empty? (:issues result))))))))

(deftest location-ref-typo-errors-in-navigate-slot
  (with-location-intents
    (fn []
      (testing "A typo'd ref is :svo/unknown-object under :strict (AC 4)"
        (let [result (validate/validate-svo
                      location-glossary test-interfaces
                      {:subject :alice :verb :navigate :frame :to
                       :object "Feeed" :interface :web}
                      {:unknown-object :strict})
              issue (first (:issues result))]
          (is (false? (:valid? result)))
          (is (= :svo/unknown-object (:type issue)))
          (is (str/includes? (:message issue) "Feeed"))))

      (testing "Same under :warn — the issue is still produced"
        (let [result (validate/validate-svo
                      location-glossary test-interfaces
                      {:subject :alice :verb :navigate :frame :to
                       :object "Feeed" :interface :web}
                      {:unknown-object :warn})]
          (is (seq (filter #(= :svo/unknown-object (:type %)) (:issues result)))))))))

(deftest location-ref-without-location-errors
  (with-location-intents
    (fn []
      (testing "Ref to an intent without :location errors under :strict"
        (let [result (validate/validate-svo
                      location-glossary test-interfaces
                      {:subject :alice :verb :navigate :frame :to
                       :object "ProductCard" :interface :web}
                      {:unknown-object :strict})
              issue (first (:issues result))]
          (is (= :svo/unknown-object (:type issue)))
          (is (str/includes? (:message issue) ":location"))))

      (testing "sl-s2oa: a renamed same-type instance CROSSES to its type for
                the location lookup — Feed has a :web path, so the :web-typed
                :mobile instance validates clean (pre-s2oa this errored: the
                instance NAME was used against the TYPE-keyed location map)"
        (let [result (validate/validate-svo
                      location-glossary
                      (assoc test-interfaces :mobile {:type :web :adapter :etaoin})
                      {:subject :alice :verb :navigate :frame :to
                       :object "Feed" :interface :mobile}
                      {:unknown-object :strict})]
          (is (empty? (filter #(= :svo/unknown-object (:type %)) (:issues result))))))

      (testing "Ref whose :location lacks the effective type's :path still
                errors (unconfigured instance reads as its own type)"
        (let [result (validate/validate-svo
                      location-glossary test-interfaces
                      {:subject :alice :verb :navigate :frame :to
                       :object "Feed" :interface :kiosk}
                      {:unknown-object :strict})]
          (is (seq (filter #(= :svo/unknown-object (:type %)) (:issues result))))))

      (testing "sl-s2oa fit-pass condition: an UNCONFIGURED type-as-name value
                (svo :interface :web, no :web entry in config) reaches the
                frame lookups too — object-kind/location-refs-frame? resolve
                via the effective type instead of nil-defaulting to :intent,
                so the named-location ref validates clean"
        (let [result (validate/validate-svo
                      location-glossary
                      {:api {:type :api :adapter :http-kit}}
                      {:subject :alice :verb :navigate :frame :to
                       :object "Feed" :interface :web}
                      {:unknown-object :strict})]
          (is (empty? (filter #(= :svo/unknown-object (:type %))
                              (:issues result)))))))))

(deftest location-literals-still-pass-in-navigate-slot
  (with-location-intents
    (fn []
      (testing "Literal URLs never classify as refs even with intents loaded (AC 3)"
        (doseq [literal ["http://localhost:9090/feed" "/feed" "example.com"
                         "about:blank" "{:css \"#a\"}"]]
          (let [result (validate/validate-svo
                        location-glossary test-interfaces
                        {:subject :alice :verb :navigate :frame :to
                         :object literal :interface :web}
                        {:unknown-object :strict})]
            (is (empty? (filter #(= :svo/unknown-object (:type %)) (:issues result)))
                (str literal " must stay a literal"))))))))

(deftest be-at-region-slot-accepts-refs
  (with-location-intents
    (fn []
      (testing "sl-q81m: the region assertion slot validates refs like navigate"
        (let [result (validate/validate-svo
                      location-glossary test-interfaces
                      {:subject :alice :verb :be :frame :at
                       :object "Feed" :interface :web}
                      {:unknown-object :strict})]
          (is (true? (:valid? result)) "valid located ref passes"))
        (let [result (validate/validate-svo
                      location-glossary test-interfaces
                      {:subject :alice :verb :be :frame :at
                       :object "/feed?tab=hot" :interface :web}
                      {:unknown-object :strict})]
          (is (true? (:valid? result)) "literals always pass")))

      (testing "QUOTED captures never classify as refs (sl-iseq: quoted =
                literal, always) — even a quoted typo or URL"
        ;; 'Feed' moved out of this list when sl-s04n added the ref-shaped
        ;; location-literal warning: still a literal, but no longer silent.
        (doseq [object ["'Feeed'" "'http://h/feed'" "'/feed'"]]
          (let [result (validate/validate-svo
                        location-glossary test-interfaces
                        {:subject :alice :verb :be :frame :at
                         :object object :interface :web}
                        {:unknown-object :strict})]
            (is (true? (:valid? result))
                (str object " is quoted → literal → passes strict")))))

      (testing "Quoted 'Feed' in the region slot gets the sl-s04n warning too
                (any ref-accepting :location frame, not just navigate)"
        (let [result (validate/validate-svo
                      location-glossary test-interfaces
                      {:subject :alice :verb :be :frame :at
                       :object "'Feed'" :interface :web}
                      {:unknown-object :strict})
              issue (first (:issues result))]
          (is (= :svo/ref-shaped-location-literal (:type issue)))
          (is (= :warn (:severity issue)))))

      (testing "typo'd ref errors WITH a did-you-mean suggestion (AC 4)"
        (let [result (validate/validate-svo
                      location-glossary test-interfaces
                      {:subject :alice :verb :be :frame :at
                       :object "Feeed" :interface :web}
                      {:unknown-object :strict})
              issue (first (:issues result))]
          (is (= :svo/unknown-object (:type issue)))
          (is (= :Feed (:suggestion issue))
              "nearest LOCATED intent is suggested")
          (is (str/includes? (:message issue) "Did you mean: :Feed?"))))

      (testing "ref to an unlocated intent gets no bogus suggestion"
        (let [result (validate/validate-svo
                      location-glossary test-interfaces
                      {:subject :alice :verb :be :frame :at
                       :object "ProductCard" :interface :web}
                      {:unknown-object :strict})
              issue (first (:issues result))]
          (is (= :svo/unknown-object (:type issue)))
          (is (nil? (:suggestion issue))))))))

(deftest at-exactly-slot-stays-literal-only
  (with-location-intents
    (fn []
      (testing "The exactly slot never classifies refs (resolution IS
                normalization) — even a typo'd bare name passes silently"
        (doseq [object ["Feed" "Feeed" "http://h/p?a=1"]]
          (let [result (validate/validate-svo
                        location-glossary test-interfaces
                        {:subject :alice :verb :be :frame :at-exactly
                         :object object :interface :web}
                        {:unknown-object :strict})]
            (is (true? (:valid? result))
                (str object " in at-exactly slot must pass (literal-only slot)"))))))))

;; -----------------------------------------------------------------------------
;; Ref-shaped quoted literal in a :location slot — case 4 of sl-s04n
;; -----------------------------------------------------------------------------

(deftest ref-shaped-quoted-location-literal-warns
  (with-location-intents
    (fn []
      (testing "Quoted 'Feed' where Feed is a named location -> :warn did-you-mean"
        (let [result (validate/validate-svo
                      location-glossary test-interfaces
                      {:subject :alice :verb :navigate :frame :to
                       :object "'Feed'" :interface :web}
                      {:unknown-object :strict})
              issue (first (:issues result))]
          (is (= :svo/ref-shaped-location-literal (:type issue)))
          (is (= :warn (:severity issue))
              "advisory only — must never block")
          (is (str/includes? (:message issue) "Did you mean Feed (unquoted)?"))))

      (testing "Quoted ref-shape that is NOT a located intent stays silent
                (asserts nothing about literal runtime semantics — sl-34ec)"
        (doseq [object ["'ProductCard'" "'Missing'"]]
          (let [result (validate/validate-svo
                        location-glossary test-interfaces
                        {:subject :alice :verb :navigate :frame :to
                         :object object :interface :web}
                        {:unknown-object :strict})]
            (is (true? (:valid? result)) (str object " must stay silent")))))

      (testing "Quoted non-ref-shaped literals stay silent"
        (doseq [object ["'/feed'" "'http://localhost:9090/feed'" "'about:blank'"]]
          (let [result (validate/validate-svo
                        location-glossary test-interfaces
                        {:subject :alice :verb :navigate :frame :to
                         :object object :interface :web}
                        {:unknown-object :strict})]
            (is (true? (:valid? result)) (str object " must stay silent")))))

      (testing "Behind the enforcement knob: silent at :off (Chair ruling 07-22)"
        (let [result (validate/validate-svo
                      location-glossary test-interfaces
                      {:subject :alice :verb :navigate :frame :to
                       :object "'Feed'" :interface :web}
                      {:unknown-object :off})]
          (is (true? (:valid? result))))))))

;; -----------------------------------------------------------------------------
;; Did-you-mean widened to :no-location errors — case 5 of sl-s04n
;; -----------------------------------------------------------------------------

(defn- with-near-name-intents
  "Located Feed + unlocated Feod (edit distance 1), for the widened
   did-you-mean on :no-location errors."
  [f]
  (let [dir (fs/create-temp-dir {:prefix "svo-nearname-"})]
    (try
      (spit (fs/file dir "feed.edn")
            (pr-str {:intent "Feed"
                     :location {:web {:path "/feed"}}
                     :elements {:title {:bindings {:web {:css "h1"}}}}}))
      (spit (fs/file dir "feod.edn")
            (pr-str {:intent "Feod"
                     :elements {:x {:bindings {:web {:css ".x"}}}}}))
      (intent-state/reload-intents! (str dir))
      (f)
      (finally
        (intent-state/clear-intents!)
        (fs/delete-tree dir)))))

(deftest no-location-error-gets-near-name-suggestion
  (with-near-name-intents
    (fn []
      (testing "Ref to an unlocated intent with a near-name LOCATED intent ->
                the pinned :no-location message plus a did-you-mean"
        (let [result (validate/validate-svo
                      location-glossary test-interfaces
                      {:subject :alice :verb :navigate :frame :to
                       :object "Feod" :interface :web}
                      {:unknown-object :strict})
              issue (first (:issues result))]
          (is (= :svo/unknown-object (:type issue)))
          (is (str/includes? (:message issue)
                             "Intent \"Feod\" declares no :location")
              "the test-pinned error text is unchanged")
          (is (= :Feed (:suggestion issue)))
          (is (str/includes? (:message issue) "Did you mean: :Feed?")))))))

;; -----------------------------------------------------------------------------
;; sl-mk0t (Warden W3): the assert-only producer-marker error has a formatter
;; -----------------------------------------------------------------------------

(deftest format-named-groups-in-assert-only-test
  (testing ":bindings/named-groups-in-assert-only renders as a console line —
            pattern, the names it would bind, the lint's pointer at captures,
            the step and its site; never the raw-map fallback with the step UUID"
    (let [step-id (random-uuid)
          out (validate/format-svo-issue
               {:type :bindings/named-groups-in-assert-only
                ;; sl-0qzd: the record carries the slot AS WRITTEN, slashes included
                :pattern "/(?<code>\\d+)/" :names [:code] :severity :error
                :message "named groups produce bindings, and 'should see ... matching' binds nothing — did you mean 'captures ... matching'?"
                :location {:step-text "Alice should see the Total matching /(?<code>\\d+)/"
                           :step-id step-id
                           :uri "/proj/sl/features/a.feature" :line 7 :column 5}})]
      (is (= (str "Pattern /(?<code>\\d+)/ names {code} in an assert-only step — "
                  "named groups produce bindings, and 'should see ... matching' binds nothing"
                  " — did you mean 'captures ... matching'?\n"
                  "       in step \"Alice should see the Total matching /(?<code>\\d+)/\"\n"
                  "       at /proj/sl/features/a.feature:7")
             out))
      (is (not (str/includes? out "SVO issue:")))
      (is (not (str/includes? out (str step-id)))
          "the console line is byte-stable run to run — no step UUID"))))

(deftest format-unnamed-only-groups-renders-the-slot-as-written-test
  (testing "sl-0qzd: :bindings/unnamed-only-groups carries the matcher slot
            as written (slashes included) and the formatter prints it as
            carried — no doubled delimiters"
    (let [out (validate/format-svo-issue
               {:type :bindings/unnamed-only-groups
                :pattern "/(\\d+)/" :severity :warn
                :location {:step-text "Alice captures the Total matching /(\\d+)/"
                           :uri "/proj/sl/features/a.feature" :line 9 :column 5}})]
      (is (= (str "Capture pattern /(\\d+)/ has only unnamed groups — it binds nothing"
                  " in step \"Alice captures the Total matching /(\\d+)/\"\n"
                  "       at /proj/sl/features/a.feature:9\n"
                  "       Name a group ((?<name>...)) to produce a {name} binding.")
             out)))))

(deftest an-overflowing-index-is-a-planning-error-not-a-bare-reference
  ;; sl-nemg (b): the ref is malformed, so validation refuses it at :error,
  ;; even at the default :unknown-object :warn (a ref-shaped object that
  ;; cannot resolve carries :severity :error) — the dry run exits 2.
  (let [result (validate/validate-svo test-glossary test-interfaces
                                      {:subject :alice :verb :click
                                       :object "Login.submit[99999999999999999999]" :interface :web}
                                      {:unknown-object :warn})
        issue (first (filter #(= :svo/unknown-object (:type %)) (:issues result)))]
    (is (false? (:valid? result)))
    (is (= :error (:severity issue)))
    (is (re-find #"an index must fit" (str (:message issue))))))

(deftest a-shape-only-element-cannot-be-clicked-and-the-plan-says-why
  ;; sl-b6dg (Tower's check): an element with an EMPTY :web binding and a
  ;; :shape is read by capture steps only; using it as something to find
  ;; is a planning error that says so, not "Map locator has no valid
  ;; selector key" at the step.
  (let [dir (fs/create-temp-dir {:prefix "shape-only-"})]
    (try
      (spit (fs/file dir "url.edn")
            (pr-str {:intent "Url"
                     :elements {:token {:bindings {:web {}} :shape "t=(?<token>\\w+)"}}}))
      (intent-state/reload-intents! (str dir))
      (let [result (validate/validate-svo test-glossary test-interfaces
                                          {:subject :alice :verb :click :object "Url.token" :interface :web}
                                          {:unknown-object :warn})
            issue (first (filter #(= :svo/unknown-object (:type %)) (:issues result)))]
        (is (false? (:valid? result)))
        (is (= :error (:severity issue)))
        (is (str/includes? (str (:message issue)) "Url.token has no web locator"))
        (is (str/includes? (str (:message issue)) "matching Url.token"))
        (is (str/ends-with? (str (get-in issue [:def-site :file])) "url.edn")))
      (finally
        (intent-state/clear-intents!)
        (fs/delete-tree dir)))))

(deftest the-unfilled-location-params-error-ignores-the-leniency-knob
  ;; sl-v3ef (b): no :unknown-object / :all :off silences it — the run
  ;; would only fail at the step
  (with-parametric-intents
    (fn []
      (doseq [enf [{:unknown-object :off} {:all :off}]]
        (testing (pr-str enf)
          (let [result (validate/validate-svo
                        location-glossary test-interfaces
                        {:subject :alice :verb :navigate :frame :to
                         :object "Article" :interface :web}
                        enf)
                issue (first (:issues result))]
            (is (= :svo/unfilled-location-params (:type issue)) (pr-str result))
            (is (= :error (:severity issue))))))
      (testing "the knob still silences an UNKNOWN location (every other location issue stays behind it)"
        (let [result (validate/validate-svo
                      location-glossary test-interfaces
                      {:subject :alice :verb :navigate :frame :to
                       :object "Nowhere" :interface :web}
                      {:unknown-object :off})]
          (is (empty? (:issues result)) (pr-str result)))))))

(deftest a-zero-index-is-a-planning-error-the-knob-cannot-silence
  ;; sl-zg4q (Chair, section G): `should not see Feed.post[0]` passed —
  ;; the look read the invalid index as absence. The ref is malformed, so
  ;; validation refuses it at :error under every :unknown-object level,
  ;; :off included (like sl-v3ef's unfilled parameter).
  (doseq [enf [nil {:unknown-object :off} {:all :off} {:unknown-object :warn}]
          [label svo] [["the object" {:subject :alice :verb :click :frame :default
                                      :object "Login.submit[0]" :interface :web}]
                       ["the object, [-0]" {:subject :alice :verb :click :frame :default
                                            :object "Login.submit[-0]" :interface :web}]
                       ["the drag TARGET" {:subject :alice :verb :drag :frame :to
                                           :object "Login.submit" :args {:target "Login.submit[0]"}
                                           :interface :web}]]]
    (testing (str label " " (pr-str enf))
      (let [glossary (assoc-in test-glossary [:verbs :web :drag]
                               {:desc "Drag" :frames {:to {:args [:target] :pattern "S drags O to TARGET"}}})
            result (validate/validate-svo glossary test-interfaces svo enf)
            zero (filter #(re-find #"1-based" (str (:message %))) (:issues result))
            issue (first zero)]
        (is (= 1 (count zero)) (pr-str result))
        (is (= :error (:severity issue)))
        (is (false? (:valid? result)) (pr-str result))
        (is (= :svo/unknown-object (:type issue)))
        (is (re-find #"intent indices are 1-based" (str (:message issue))))
        (when (:args svo) (is (= :target (:arg issue))))))))
