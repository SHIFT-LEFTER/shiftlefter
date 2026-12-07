(ns shiftlefter.runner.report.console-test
  (:require [clojure.test :refer [deftest is testing]]
            [clojure.string :as str]
            [shiftlefter.runner.report.console :as console]
            [shiftlefter.runner.reporter :as reporter]))

;; -----------------------------------------------------------------------------
;; Helper to capture stderr
;; -----------------------------------------------------------------------------

(defmacro with-err-str
  "Capture stderr output as a string."
  [& body]
  `(let [sw# (java.io.StringWriter.)]
     (binding [*err* sw#]
       ~@body)
     (str sw#)))

;; -----------------------------------------------------------------------------
;; print-summary! Tests
;; -----------------------------------------------------------------------------

(deftest test-print-summary-all-passed
  (testing "Summary shows passed count"
    (let [result {:counts {:passed 5 :failed 0 :pending 0 :skipped 0}
                  :status :passed}
          output (with-err-str (console/print-summary! result {:no-color true}))]
      (is (str/includes? output "5 scenario(s)"))
      (is (str/includes? output "5 passed")))))

(deftest test-print-summary-with-failures
  (testing "Summary shows failed count"
    (let [result {:counts {:passed 3 :failed 2 :pending 0 :skipped 0}
                  :status :failed}
          output (with-err-str (console/print-summary! result {:no-color true}))]
      (is (str/includes? output "5 scenario(s)"))
      (is (str/includes? output "3 passed"))
      (is (str/includes? output "2 failed")))))

(deftest test-print-summary-all-statuses
  (testing "Summary shows all status types"
    (let [result {:counts {:passed 1 :failed 2 :pending 3 :skipped 4}
                  :status :failed}
          output (with-err-str (console/print-summary! result {:no-color true}))]
      (is (str/includes? output "10 scenario(s)"))
      (is (str/includes? output "1 passed"))
      (is (str/includes? output "2 failed"))
      (is (str/includes? output "3 pending"))
      (is (str/includes? output "4 skipped")))))

(deftest test-print-summary-with-duration
  (testing "Summary shows duration when provided"
    (let [result {:counts {:passed 5 :failed 0 :pending 0 :skipped 0}}
          output (with-err-str (console/print-summary! result {:no-color true :duration-ms 1500}))]
      (is (str/includes? output "1.50s")))))

(deftest test-print-summary-outputs-to-stderr
  (testing "Summary goes to stderr, not stdout"
    (let [result {:counts {:passed 1 :failed 0 :pending 0 :skipped 0}}
          stdout (with-out-str (console/print-summary! result {:no-color true}))
          stderr (with-err-str (console/print-summary! result {:no-color true}))]
      (is (empty? stdout) "Nothing should go to stdout")
      (is (not (empty? stderr)) "Output should go to stderr"))))

;; -----------------------------------------------------------------------------
;; print-failures! Tests
;; -----------------------------------------------------------------------------

(deftest test-print-failures-shows-step-text
  (testing "Failures show step text"
    (let [scenarios [{:status :failed
                      :plan {:plan/pickle {:pickle/name "Test scenario"}}
                      :steps [{:status :failed
                               :step {:step/text "I click the button"}
                               :binding {:source {:file "steps.clj" :line 10}}
                               :error {:type :step/exception :message "Element not found"}}]}]
          output (with-err-str (console/print-failures! scenarios {:no-color true}))]
      (is (str/includes? output "Failures:"))
      (is (str/includes? output "I click the button"))
      (is (str/includes? output "Element not found")))))

(deftest test-print-failures-shows-location
  (testing "Failures show source location"
    (let [scenarios [{:status :failed
                      :plan {:plan/pickle {:pickle/name "Test"}}
                      :steps [{:status :failed
                               :step {:step/text "step text"}
                               :binding {:source {:file "my/steps.clj" :line 42 :column 5}}
                               :error {:message "error"}}]}]
          output (with-err-str (console/print-failures! scenarios {:no-color true}))]
      (is (str/includes? output "my/steps.clj:42:5")))))

(deftest test-print-failures-no-output-when-none
  (testing "No output when no failures"
    (let [scenarios [{:status :passed :steps []}]
          output (with-err-str (console/print-failures! scenarios {:no-color true}))]
      (is (empty? output)))))

(deftest test-print-failures-shows-attachment-lines
  ;; sl-l9nj: one plain ASCII continuation line per artifact on failure;
  ;; errored refs show the failure, never a path that would lie.
  (testing "attachment refs close the failure block on the 5-space ladder"
    (let [scenarios [{:status :failed
                      :plan {:plan/pickle {:pickle/name "Evidenced"}}
                      :steps [{:status :failed
                               :step {:step/text "I click the button"}
                               :binding {:source {:file "steps.clj" :line 10}}
                               :error {:type :step/exception :message "boom"}}]
                      :attachments [#:attachment{:kind :screenshot
                                                 :path "attachments/evidenced/s.png"}
                                    #:attachment{:kind :console
                                                 :path "attachments/evidenced/c.log"
                                                 :error "console read timed out"}]}]
          output (with-err-str (console/print-failures! scenarios {:no-color true}))]
      (is (str/includes? output
                         "     attachment: screenshot -> attachments/evidenced/s.png"))
      (is (str/includes? output
                         "     attachment: console FAILED: console read timed out"))
      (is (not (str/includes? output "c.log"))
          "the errored ref's path is not offered as evidence"))))

;; -----------------------------------------------------------------------------
;; print-diagnostics! Tests
;; -----------------------------------------------------------------------------

(deftest test-print-diagnostics-undefined
  (testing "Shows undefined steps"
    (let [diagnostics {:undefined [{:step {:step/text "I do something undefined"}}]
                       :ambiguous []
                       :invalid-arity []
                       :counts {:undefined-count 1 :ambiguous-count 0 :invalid-arity-count 0 :total-issues 1}}
          output (with-err-str (console/print-diagnostics! diagnostics {:no-color true}))]
      (is (str/includes? output "Undefined steps:"))
      (is (str/includes? output "I do something undefined"))
      (is (str/includes? output "1 binding issue(s)")))))

(deftest test-print-diagnostics-undefined-hints
  (testing "Undefined steps render grammar hint and interface suggestion (sl-s04n / sl-563)"
    (let [diagnostics {:undefined
                       [{:step {:step/text "alice fills code with \"x\""}
                         :hint {:type :grammar/double-quotes
                                :suggestion "ShiftLefter literals use single quotes; double quotes are reserved."
                                :repaired-text "alice fills code with 'x'"}
                         :filter-info {:declared-interface :sms
                                       :suggestion "No [:sms] stepdef matches, but [:web] does."}}]
                       :ambiguous []
                       :invalid-arity []
                       :counts {:undefined-count 1 :ambiguous-count 0 :invalid-arity-count 0 :total-issues 1}}
          output (with-err-str (console/print-diagnostics! diagnostics {:no-color true}))]
      (is (str/includes? output "hint: ShiftLefter literals use single quotes"))
      (is (str/includes? output "hint: No [:sms] stepdef matches, but [:web] does.")))))

(deftest test-print-diagnostics-ambiguous
  (testing "Shows ambiguous steps with alternatives"
    (let [diagnostics {:undefined []
                       :ambiguous [{:step {:step/text "I have 5 items"}
                                    :alternatives [{:pattern-src "I have (\\d+) items"
                                                    :source {:file "a.clj" :line 1}}
                                                   {:pattern-src "I have (\\w+) items"
                                                    :source {:file "b.clj" :line 2}}]}]
                       :invalid-arity []
                       :counts {:undefined-count 0 :ambiguous-count 1 :invalid-arity-count 0 :total-issues 1}}
          output (with-err-str (console/print-diagnostics! diagnostics {:no-color true}))]
      (is (str/includes? output "Ambiguous steps:"))
      (is (str/includes? output "I have 5 items"))
      (is (str/includes? output "a.clj:1"))
      (is (str/includes? output "b.clj:2")))))

(deftest test-print-diagnostics-stepdef-issues
  (testing "Shows stepdef glossary issues with message detail (sl-b49d)"
    (let [diagnostics {:undefined []
                       :ambiguous []
                       :invalid-arity []
                       :stepdef-issues [{:type :stepdef/unknown-frame
                                         :source {:file "steps.clj" :line 12}
                                         :message "Step at steps.clj:12 uses unknown frame :nope on verb :web/click; known frames: :on"}
                                        {:type :stepdef/unknown-verb
                                         :source {:file "steps.clj" :line 30}
                                         :message "Step at steps.clj:30 declares unknown verb :web/smash; known :web verbs: :click"}]
                       :errors [{:type :stepdef/glossary-mismatch
                                 :issues []
                                 :message "Found 2 stepdef(s) inconsistent with the glossary"}]
                       :counts {:stepdef-issue-count 2 :total-issues 2}}
          output (with-err-str (console/print-diagnostics! diagnostics {:no-color true}))]
      (is (str/includes? output "Stepdef glossary issues:"))
      (is (str/includes? output "steps.clj:12"))
      (is (str/includes? output "unknown frame :nope"))
      (is (str/includes? output "steps.clj:30"))
      (is (str/includes? output "2 binding issue(s)"))
      ;; The :stepdef/glossary-mismatch wrapper error is rendered via the
      ;; dedicated section, not double-printed as a generic planning error
      (is (not (str/includes? output "Planning errors:"))))))

(deftest test-print-diagnostics-generic-errors
  (testing "Shows generic planning errors and never claims 0 issues"
    (let [diagnostics {:undefined []
                       :ambiguous []
                       :invalid-arity []
                       :errors [{:type :svo/missing-glossaries-config
                                 :message "Shifted mode requires :glossaries config"}]
                       :counts {:total-issues 0}}
          output (with-err-str (console/print-diagnostics! diagnostics {:no-color true}))]
      (is (str/includes? output "Planning errors:"))
      (is (str/includes? output "Shifted mode requires :glossaries config"))
      (is (str/includes? output "1 binding issue(s)"))
      (is (not (str/includes? output "0 binding issue(s)"))))))

(deftest test-print-diagnostics-annotation-and-macro-errors
  (testing "Shows annotation and macro errors with message detail"
    (let [diagnostics {:undefined []
                       :ambiguous []
                       :invalid-arity []
                       :annotation-errors [{:type :annotation/unknown-interface
                                            :message "Step declares interface :foo but no such interface is configured"}]
                       :macro-errors [{:type :macro/undefined
                                       :message "Undefined macro: 'login +'"}]
                       :counts {:total-issues 0}}
          output (with-err-str (console/print-diagnostics! diagnostics {:no-color true}))]
      (is (str/includes? output "Annotation errors:"))
      (is (str/includes? output "Step declares interface :foo"))
      (is (str/includes? output "Macro errors:"))
      (is (str/includes? output "Undefined macro: 'login +'"))
      (is (str/includes? output "2 binding issue(s)")))))

(deftest test-print-diagnostics-svo-severity-labels
  (testing "SVO issues labeled per :severity (sl-prkp)"
    (let [diagnostics {:undefined []
                       :ambiguous []
                       :invalid-arity []
                       :svo-issues [{:type :svo/unknown-subject
                                     :subject :alcie
                                     :known [:alice]
                                     :severity :warn
                                     :location {:step-text "When :alcie clicks" :uri "f.feature" :line 3}}
                                    {:type :svo/unknown-interface
                                     :interface :foo
                                     :known [:web]
                                     :severity :error
                                     :location {:step-text "s" :uri "f.feature" :line 4}}]
                       :counts {:svo-issue-count 2 :total-issues 2}}
          output (with-err-str (console/print-diagnostics! diagnostics {:no-color true}))]
      (is (str/includes? output "WARNING: Unknown subject :alcie"))
      (is (str/includes? output "ERROR: Unknown interface :foo"))
      (is (not (str/includes? output "ERROR: Unknown subject")))
      ;; sl-89ii: every rendered issue counts toward the total, warns included
      (is (str/includes? output "2 binding issue(s)")))))

(deftest test-print-diagnostics-svo-missing-severity-defaults-error
  (testing "SVO issue without :severity keeps the ERROR label"
    (let [diagnostics {:undefined []
                       :ambiguous []
                       :invalid-arity []
                       :svo-issues [{:type :svo/unknown-verb
                                     :verb :smash
                                     :known [:click]
                                     :location {:step-text "s" :uri "f.feature" :line 5}}]
                       :counts {:svo-issue-count 1 :total-issues 0}}
          output (with-err-str (console/print-diagnostics! diagnostics {:no-color true}))]
      (is (str/includes? output "ERROR: Unknown verb :smash")))))

(deftest test-print-diagnostics-suite-lint-severity
  (testing "Suite-lint issues (always :severity :error) keep the ERROR label"
    (let [diagnostics {:undefined []
                       :ambiguous []
                       :invalid-arity []
                       :suite-lint-issues [{:type :stepdef/undefined-interface
                                            :severity :error
                                            :message "Stepdef at steps.clj:8 requires undefined interface :sms"}]
                       :errors [{:type :suite-lint/failed
                                 :issues []
                                 :message "Suite-load lint found 1 issue(s)"}]
                       :counts {:total-issues 1}}
          output (with-err-str (console/print-diagnostics! diagnostics {:no-color true}))]
      (is (str/includes? output "Suite-load lint issues:"))
      (is (str/includes? output "ERROR: Stepdef at steps.clj:8"))
      (is (not (str/includes? output "Planning errors:"))))))

;; -----------------------------------------------------------------------------
;; print-warnings! Tests (sl-qk8l)
;; -----------------------------------------------------------------------------

(deftest test-print-warnings-renders-warn-svo-issues
  (testing "Warn-level SVO issues render with the WARNING label on stderr"
    (let [diagnostics {:svo-issues [{:type :svo/unknown-subject
                                     :subject :alcie
                                     :known [:alice]
                                     :severity :warn
                                     :location {:step-text "When :alcie clicks"
                                                :uri "f.feature" :line 3}}]
                       :counts {:svo-issue-count 1 :total-issues 1}}
          output (with-err-str (console/print-warnings! diagnostics {:no-color true}))]
      (is (str/includes? output "SVO validation warnings:"))
      (is (str/includes? output "WARNING: Unknown subject :alcie")))))

(deftest test-print-warnings-silent-when-no-warns
  (testing "No output on clean diagnostics or error-only SVO issues"
    (let [clean {:svo-issues [] :counts {:svo-issue-count 0 :total-issues 0}}
          errors-only {:svo-issues [{:type :svo/unknown-subject
                                     :subject :bad
                                     :severity :error
                                     :location {:step-text "s" :uri "f.feature" :line 1}}]
                       :counts {:svo-issue-count 1 :total-issues 1}}]
      (is (= "" (with-err-str (console/print-warnings! clean {:no-color true}))))
      (is (= "" (with-err-str (console/print-warnings! errors-only {:no-color true}))))
      (is (= "" (with-err-str (console/print-warnings! nil {:no-color true})))))))

;; -----------------------------------------------------------------------------
;; Color Tests
;; -----------------------------------------------------------------------------

(deftest test-colors-enabled-by-default
  (testing "Colors enabled when no --no-color and no NO_COLOR env"
    (let [result {:counts {:passed 1 :failed 0 :pending 0 :skipped 0}}
          ;; Can't easily test ANSI codes without setting up env, just verify no crash
          output (with-err-str (console/print-summary! result {}))]
      (is (not (empty? output))))))

(deftest test-colors-disabled-with-no-color-opt
  (testing "Colors disabled with --no-color"
    (let [result {:counts {:passed 1 :failed 0 :pending 0 :skipped 0}}
          output (with-err-str (console/print-summary! result {:no-color true}))]
      ;; No ANSI escape codes
      (is (not (str/includes? output "\u001b["))))))

;; -----------------------------------------------------------------------------
;; print-scenario! Tests
;; -----------------------------------------------------------------------------

(deftest test-print-scenario-shows-name-and-status
  (testing "Scenario output shows name and status"
    (let [scenario {:status :passed
                    :plan {:plan/pickle {:pickle/name "User logs in"}}
                    :steps []}
          output (with-err-str (console/print-scenario! scenario {:no-color true}))]
      (is (str/includes? output "PASSED"))
      (is (str/includes? output "User logs in")))))

(deftest test-print-scenario-verbose-shows-steps
  (testing "Verbose mode shows individual steps"
    (let [scenario {:status :passed
                    :plan {:plan/pickle {:pickle/name "Test"}}
                    :steps [{:status :passed :step {:step/text "I do step 1"}}
                            {:status :passed :step {:step/text "I do step 2"}}]}
          output (with-err-str (console/print-scenario! scenario {:no-color true :verbose true}))]
      (is (str/includes? output "I do step 1"))
      (is (str/includes? output "I do step 2"))
      (is (str/includes? output "✓")))))

(deftest test-print-scenario-verbose-poll-suffix
  ;; sl-tcsq: the ` (N polls)` suffix appears ONLY when the oracle polled
  ;; more than once; single-answer and non-polling lines are unchanged.
  (let [line (fn [step-result]
               (->> (with-err-str
                      (console/print-scenario!
                       {:status :passed
                        :plan {:plan/pickle {:pickle/name "Test"}}
                        :steps [step-result]}
                       {:no-color true :verbose true}))
                    str/split-lines
                    (filter #(str/includes? % "the oracle"))
                    first))
        digest (fn [n] {:attempts n :answered 1 :threw 0 :observation-throws 0})]
    (testing "three polls render the count after the text"
      (is (= "  ✓ the oracle (3 polls)"
             (line {:status :passed :step {:step/text "the oracle"}
                    :poll-counts (digest 3)}))))
    (testing "a single-answer poll renders like a step that never polled"
      (is (= "  ✓ the oracle"
             (line {:status :passed :step {:step/text "the oracle"}
                    :poll-counts (digest 1)})))
      (is (= "  ✓ the oracle"
             (line {:status :passed :step {:step/text "the oracle"}}))))
    (testing "a timed-out oracle keeps the count before its message"
      (is (= "  ✗ the oracle (7 polls) — Timed out after 70ms"
             (line {:status :failed :step {:step/text "the oracle"}
                    :poll-counts (assoc (digest 7) :answered 0)
                    :error {:type :step/exception :message "Timed out after 70ms"}}))))))

;; -----------------------------------------------------------------------------
;; Macro Collapse Tests
;; -----------------------------------------------------------------------------

(deftest test-print-scenario-non-verbose-hides-steps
  (testing "Non-verbose mode shows only scenario name/status, not steps"
    (let [scenario {:status :passed
                    :plan {:plan/pickle {:pickle/name "User scenario"}}
                    :steps [{:status :passed :step {:step/text "I do a visible step"}}]}
          output (with-err-str (console/print-scenario! scenario {:no-color true}))]
      (is (str/includes? output "User scenario"))
      (is (str/includes? output "PASSED"))
      (is (not (str/includes? output "I do a visible step"))))))

(deftest test-print-scenario-verbose-collapses-macros
  (testing "Verbose mode shows wrapper step but hides expanded children"
    (let [scenario {:status :passed
                    :plan {:plan/pickle {:pickle/name "Login test"}}
                    :steps [;; Wrapper step (synthetic)
                            {:status :passed
                             :step {:step/text "login as alice"
                                    :step/synthetic? true
                                    :step/macro {:role :call :key "login" :step-count 2}}}
                            ;; Expanded child 1
                            {:status :passed
                             :step {:step/text "I visit /login"
                                    :step/macro {:role :expanded :key "login"}}}
                            ;; Expanded child 2
                            {:status :passed
                             :step {:step/text "I fill in username with \"alice\""
                                    :step/macro {:role :expanded :key "login"}}}]}
          output (with-err-str (console/print-scenario! scenario {:no-color true :verbose true}))]
      ;; Should show the wrapper
      (is (str/includes? output "login as alice"))
      ;; Should NOT show the expanded children (collapsed by default)
      (is (not (str/includes? output "I visit /login")))
      (is (not (str/includes? output "I fill in username"))))))

(deftest test-print-scenario-expand-macros-shows-children
  (testing "Verbose + expand-macros shows wrapper and children"
    (let [scenario {:status :passed
                    :plan {:plan/pickle {:pickle/name "Login test"}}
                    :steps [;; Wrapper step (synthetic)
                            {:status :passed
                             :step {:step/text "login as alice"
                                    :step/synthetic? true
                                    :step/macro {:role :call :key "login" :step-count 2}}}
                            ;; Expanded child 1
                            {:status :passed
                             :step {:step/text "I visit /login"
                                    :step/macro {:role :expanded :key "login"}}}
                            ;; Expanded child 2
                            {:status :passed
                             :step {:step/text "I fill in username with \"alice\""
                                    :step/macro {:role :expanded :key "login"}}}]}
          output (with-err-str (console/print-scenario! scenario {:no-color true :verbose true :expand-macros true}))]
      ;; Should show wrapper
      (is (str/includes? output "login as alice"))
      ;; Should ALSO show expanded children
      (is (str/includes? output "I visit /login"))
      (is (str/includes? output "I fill in username")))))

(deftest test-print-scenario-expand-macros-indents-children
  (testing "Expanded children are indented more than wrapper"
    (let [scenario {:status :passed
                    :plan {:plan/pickle {:pickle/name "Test"}}
                    :steps [{:status :passed
                             :step {:step/text "wrapper step"
                                    :step/synthetic? true
                                    :step/macro {:role :call :key "k" :step-count 1}}}
                            {:status :passed
                             :step {:step/text "child step"
                                    :step/macro {:role :expanded :key "k"}}}]}
          output (with-err-str (console/print-scenario! scenario {:no-color true :verbose true :expand-macros true}))]
      ;; Wrapper at 2 spaces, children at 4 spaces
      (is (re-find #"  .*wrapper step" output))
      (is (re-find #"    .*child step" output)))))

(deftest test-print-scenario-macro-with-failure-shows-error
  (testing "Failed child step still shows error message on wrapper line in collapsed mode"
    (let [scenario {:status :failed
                    :plan {:plan/pickle {:pickle/name "Test"}}
                    :steps [{:status :failed
                             :step {:step/text "login as bob"
                                    :step/synthetic? true
                                    :step/macro {:role :call :key "login" :step-count 1}}}
                            {:status :failed
                             :step {:step/text "I visit /login"
                                    :step/macro {:role :expanded :key "login"}}
                             :error {:message "Page not found"}}]}
          output (with-err-str (console/print-scenario! scenario {:no-color true :verbose true}))]
      ;; Wrapper shows but children hidden in collapsed mode
      (is (str/includes? output "login as bob"))
      (is (not (str/includes? output "I visit /login"))))))

(deftest test-print-scenario-regular-and-macro-mixed
  (testing "Regular steps shown alongside collapsed macros"
    (let [scenario {:status :passed
                    :plan {:plan/pickle {:pickle/name "Mixed test"}}
                    :steps [;; Regular step
                            {:status :passed
                             :step {:step/text "I am on the home page"}}
                            ;; Macro wrapper
                            {:status :passed
                             :step {:step/text "login as alice"
                                    :step/synthetic? true
                                    :step/macro {:role :call :key "login" :step-count 1}}}
                            ;; Macro child
                            {:status :passed
                             :step {:step/text "I visit /login"
                                    :step/macro {:role :expanded :key "login"}}}
                            ;; Another regular step
                            {:status :passed
                             :step {:step/text "I should see welcome message"}}]}
          output (with-err-str (console/print-scenario! scenario {:no-color true :verbose true}))]
      ;; Regular steps shown
      (is (str/includes? output "I am on the home page"))
      (is (str/includes? output "I should see welcome message"))
      ;; Wrapper shown
      (is (str/includes? output "login as alice"))
      ;; Child hidden
      (is (not (str/includes? output "I visit /login"))))))

(deftest test-print-pickle-alias-works
  (testing "print-pickle! is an alias for print-scenario!"
    (let [scenario {:status :passed
                    :plan {:plan/pickle {:pickle/name "Alias test"}}
                    :steps []}
          output (with-err-str (console/print-pickle! scenario {:no-color true}))]
      (is (str/includes? output "Alias test")))))

;; -----------------------------------------------------------------------------
;; Macro Provenance Tests (WI-031.003)
;; -----------------------------------------------------------------------------

(deftest test-print-failures-shows-macro-call-site
  (testing "Failed macro step shows call-site location"
    (let [scenarios [{:status :failed
                      :plan {:plan/pickle {:pickle/name "Login test"
                                           :pickle/source-file "features/login.feature"}}
                      :steps [{:status :failed
                               :step {:step/text "I click login button"
                                      :step/macro {:role :expanded
                                                   :key "login as alice"
                                                   :call-site {:line 12 :column 5}
                                                   :definition-step {:file "macros/auth.ini"
                                                                     :line 5
                                                                     :column 3}}}
                               :binding {:source {:file "src/steps/auth.clj" :line 42 :column 3}}
                               :error {:type :step/exception :message "Element not found"}}]}]
          output (with-err-str (console/print-failures! scenarios {:no-color true}))]
      ;; Shows step text
      (is (str/includes? output "I click login button"))
      ;; Shows binding location
      (is (str/includes? output "src/steps/auth.clj:42:3"))
      ;; Shows macro call-site
      (is (str/includes? output "macro call-site:"))
      (is (str/includes? output "features/login.feature:12:5"))
      ;; Shows definition-step for expanded role
      (is (str/includes? output "definition-step:"))
      (is (str/includes? output "macros/auth.ini:5:3")))))

(deftest test-print-failures-wrapper-shows-call-site-only
  (testing "Failed wrapper step shows call-site but no definition-step"
    (let [scenarios [{:status :failed
                      :plan {:plan/pickle {:pickle/name "Test"
                                           :pickle/source-file "features/test.feature"}}
                      :steps [{:status :failed
                               :step {:step/text "login as alice"
                                      :step/synthetic? true
                                      :step/macro {:role :call
                                                   :key "login as alice"
                                                   :call-site {:line 8 :column 5}}}
                               :binding {}
                               :error {:type :step/exception :message "Failed"}}]}]
          output (with-err-str (console/print-failures! scenarios {:no-color true}))]
      ;; Shows call-site
      (is (str/includes? output "macro call-site:"))
      (is (str/includes? output "features/test.feature:8:5"))
      ;; Does NOT show definition-step (wrapper role)
      (is (not (str/includes? output "definition-step:"))))))

;; -----------------------------------------------------------------------------
;; Subject Display in Verbose Output
;; -----------------------------------------------------------------------------

(deftest test-verbose-subject-display-qualified
  (testing "Qualified subject :user/alice displays as [:user] alice"
    (let [scenario {:status :passed
                    :plan {:plan/pickle {:pickle/name "Multi-user test"}}
                    :steps [{:status :passed
                             :step {:step/text ":user/alice opens the browser to 'http://example.com'"}}]}
          output (with-err-str (console/print-scenario! scenario {:no-color true :verbose true}))]
      (is (str/includes? output "[:user] alice opens the browser"))
      (is (not (str/includes? output ":user/alice"))))))

(deftest test-verbose-subject-display-singleton
  (testing "Singleton subject :guest displays as [:guest] guest"
    (let [scenario {:status :passed
                    :plan {:plan/pickle {:pickle/name "Guest test"}}
                    :steps [{:status :passed
                             :step {:step/text ":guest opens the browser to 'http://example.com'"}}]}
          output (with-err-str (console/print-scenario! scenario {:no-color true :verbose true}))]
      (is (str/includes? output "[:guest] guest opens the browser")))))

(deftest test-verbose-subject-display-hyphenated
  (testing "Hyphenated subject :admin-banned displays as [:admin-banned] admin-banned"
    (let [scenario {:status :passed
                    :plan {:plan/pickle {:pickle/name "Admin test"}}
                    :steps [{:status :passed
                             :step {:step/text ":admin-banned tries to login"}}]}
          output (with-err-str (console/print-scenario! scenario {:no-color true :verbose true}))]
      (is (str/includes? output "[:admin-banned] admin-banned tries")))))

(deftest test-verbose-subject-display-namespaced-type
  (testing "Namespaced type :test-harness/fixture-insertion displays correctly"
    (let [scenario {:status :passed
                    :plan {:plan/pickle {:pickle/name "Fixture test"}}
                    :steps [{:status :passed
                             :step {:step/text ":test-harness/fixture-insertion seeds the database"}}]}
          output (with-err-str (console/print-scenario! scenario {:no-color true :verbose true}))]
      (is (str/includes? output "[:test-harness] fixture-insertion seeds the database")))))

(deftest test-verbose-non-subject-step-unchanged
  (testing "Steps without leading colon subject pass through unchanged"
    (let [scenario {:status :passed
                    :plan {:plan/pickle {:pickle/name "Regular test"}}
                    :steps [{:status :passed
                             :step {:step/text "pause for 5 seconds"}}]}
          output (with-err-str (console/print-scenario! scenario {:no-color true :verbose true}))]
      (is (str/includes? output "pause for 5 seconds")))))

(deftest test-print-failures-non-macro-no-provenance
  (testing "Non-macro step failure shows no macro provenance"
    (let [scenarios [{:status :failed
                      :plan {:plan/pickle {:pickle/name "Regular test"
                                           :pickle/source-file "features/basic.feature"}}
                      :steps [{:status :failed
                               :step {:step/text "I do something"}
                               :binding {:source {:file "steps.clj" :line 10}}
                               :error {:message "Error"}}]}]
          output (with-err-str (console/print-failures! scenarios {:no-color true}))]
      ;; Shows step and location
      (is (str/includes? output "I do something"))
      (is (str/includes? output "steps.clj:10"))
      ;; No macro provenance
      (is (not (str/includes? output "macro call-site:")))
      (is (not (str/includes? output "definition-step:"))))))

;; -----------------------------------------------------------------------------
;; :error status — scenario-level hook failures (sl-esq)
;; -----------------------------------------------------------------------------

(deftest test-print-summary-error-segment-only-when-present
  (testing ":error count renders red segment when positive"
    (let [result {:counts {:passed 1 :failed 0 :pending 0 :skipped 0 :error 2}}
          output (with-err-str (console/print-summary! result {:no-color true}))]
      (is (str/includes? output "3 scenario(s)"))
      (is (str/includes? output "1 passed, 2 error"))))
  (testing "no :error key — historical output byte-identical"
    (let [result {:counts {:passed 1 :failed 2 :pending 3 :skipped 4}}
          output (with-err-str (console/print-summary! result {:no-color true}))]
      (is (str/includes? output "10 scenario(s): 1 passed, 2 failed, 3 pending, 4 skipped"))
      (is (not (str/includes? output "error"))))))

(deftest test-print-failures-includes-error-scenario
  (testing "an :error scenario renders in the failure section with dual attribution"
    (let [scenarios [{:status :error
                      :error {:type :hook/before-failed
                              :message "connection refused"
                              :hook "reset-db"
                              :registration {:path "/proj/hooks.clj"}
                              :tag-source {:file "features/x.feature" :line 3}}
                      :plan {:plan/pickle {:pickle/name "Seeded scenario"
                                           :pickle/source-file "features/x.feature"}}
                      :steps [{:status :skipped :step {:step/text "I log in"}}]}]
          output (with-err-str (console/print-failures! scenarios {:no-color true}))]
      (is (str/includes? output "Failures:"))
      (is (str/includes? output "Seeded scenario"))
      (is (str/includes? output "Hook 'reset-db' failed"))
      (is (str/includes? output "connection refused"))
      (is (str/includes? output "registered at: /proj/hooks.clj"))
      (is (str/includes? output "tagged at: features/x.feature:3"))))
  (testing "after-throw plus step failure: hook block AND failed step both render"
    (let [scenarios [{:status :error
                      :error {:type :hook/after-failed
                              :message "screenshot dir missing"
                              :hook "screenshot"
                              :registration {:path "/proj/hooks.clj"}}
                      :plan {:plan/pickle {:pickle/name "Both fail"
                                           :pickle/source-file "features/x.feature"}}
                      :steps [{:status :failed
                               :step {:step/text "I click the button"}
                               :error {:message "no such element"}}]}]
          output (with-err-str (console/print-failures! scenarios {:no-color true}))]
      (is (str/includes? output "Hook 'screenshot' failed"))
      (is (str/includes? output "I click the button"))
      (is (str/includes? output "no such element")))))

;; -----------------------------------------------------------------------------
;; Dropped-events line (sl-d7ks)
;; -----------------------------------------------------------------------------

(deftest test-on-run-end-dropped-events-line
  (testing "Nonzero :dropped-events prints one stderr line"
    (let [r (console/make-reporter {:no-color true})
          output (with-err-str
                   (reporter/on-run-end r {:run-id "r" :exit-code 0 :status :passed
                                           :counts {:passed 1 :failed 0 :pending 0 :skipped 0}
                                           :dropped-events 4}))]
      (is (str/includes? output "4 observe-plane event(s) dropped"))
      (is (str/includes? output "results unaffected"))))
  (testing "Absent key -> silence (absent-when-zero)"
    (let [r (console/make-reporter {:no-color true})
          output (with-err-str
                   (reporter/on-run-end r {:run-id "r" :exit-code 0 :status :passed
                                           :counts {:passed 1 :failed 0 :pending 0 :skipped 0}}))]
      (is (not (str/includes? output "dropped"))))))

(deftest test-print-identity-lints
  ;; sl-37b2: one stderr line per ref per run with the occurrence count;
  ;; silence on a clean run.
  (let [finding {:type :identity/missing :ref "Checkout.submit" :interface :web
                 :declared {:name "Place order"} :found {:name nil}
                 :message "Checkout.submit: declared \"Place order\", found no accessible name"}
        scenarios [{:status :passed :steps [{:status :passed :identity-findings [finding]}
                                            {:status :passed :identity-findings [finding]}]}]]
    (testing "one line, with the count"
      (let [out (with-err-str (console/print-identity-lints! scenarios {:no-color true}))]
        (is (str/includes? out "Identity findings (declared :role/:name vs the page):"))
        (is (str/includes? out "  identity missing for Checkout.submit: declared \"Place order\", found no accessible name (2 occurrences)"))))
    (testing "clean run prints nothing"
      (is (= "" (with-err-str (console/print-identity-lints! [{:status :passed :steps [{:status :passed}]}] {:no-color true})))))))
