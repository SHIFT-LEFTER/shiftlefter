(ns shiftlefter.runner.macros-in-outlines-test
  "sl-7wye6, through a real run: macro calls in a Scenario Outline and in
   the Background before one. A temp project with a macro registry is run
   with `rc/execute!`; the verdicts, the steps each row ran, and the JUnit
   report's name and line for each row are checked. Then the two ways it
   can go wrong: a step that fails inside a Background macro (every row
   fails, the report says which macro and where it was called), and a row
   whose value names no macro (planning error for that row, nothing runs)."
  (:require [babashka.fs :as fs]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.runner.core :as rc]))

(def ^:private macros-ini
  (str "name = login as alice\n"
       "description = two steps\n"
       "steps =\n"
       "  Given I visit the login page\n"
       "  Then I should see the welcome message\n\n"
       "name = top up by 2\n"
       "description = adds two\n"
       "steps =\n"
       "  When I add 2 more items\n\n"
       "name = top up by 3\n"
       "description = adds three\n"
       "steps =\n"
       "  When I add 3 more items\n\n"
       "name = break things\n"
       "description = its second step fails\n"
       "steps =\n"
       "  Given corpus no-op\n"
       "  When corpus fails deliberately\n"))

(defn- outline-feature
  "A Background macro, a plain scenario, and an outline whose macro call
   carries a row value. Rows are on lines 16 and 17."
  [background-call third-more]
  (str "Feature: macros in outlines\n"                      ; 1
       "\n"
       "  Background:\n"
       "    Given " background-call " +\n"                  ; 4
       "\n"
       "  Scenario: plain\n"                                ; 6
       "    Then I should see the dashboard\n"
       "\n"
       "  Scenario Outline: a cart of <n>\n"                ; 9
       "    Given I have <n> items in my cart\n"
       "    When top up by <more> +\n"                      ; 11
       "    Then I should have <total> items total\n"
       "\n"
       "    Examples:\n"
       "      | n | more | total |\n"
       "      | 1 | 2    | 3     |\n"                       ; 16
       "      | 4 | " third-more "    | 7     |\n"))         ; 17

(defn- run-feature!
  "Write `feature` into a temp project and run it. Returns the result, what
   was printed, and the JUnit report's text (nil when none was written)."
  [feature]
  (let [dir (str (fs/create-temp-dir {:prefix "sl-macros-in-outlines-"}))
        junit (str (fs/path dir "junit.xml"))]
    (try
      (spit (str (fs/path dir "macros.ini")) macros-ini)
      (spit (str (fs/path dir "outline.feature")) feature)
      (spit (str (fs/path dir "shiftlefter.edn"))
            (pr-str {:runner {:macros {:enabled? true
                                       :registry-paths [(str (fs/path dir "macros.ini"))]}}}))
      (let [out (java.io.StringWriter.) err (java.io.StringWriter.)
            result (binding [*out* out *err* err]
                     (rc/execute! {:paths [(str (fs/path dir "outline.feature"))]
                                   :config-path (str (fs/path dir "shiftlefter.edn"))
                                   :step-paths ["test/fixtures/steps/"]
                                   :junit-xml junit
                                   :no-color true :results-dir? false}))]
        {:result result
         :said (str out "\n" err)
         :junit (when (fs/exists? junit) (slurp junit))})
      (finally (fs/delete-tree dir)))))

(defn- ran
  "[status text] for each step of each scenario, in order."
  [result]
  (mapv (fn [scenario]
          (mapv (fn [s] [(:status s) (-> s :step :step/text)]) (:steps scenario)))
        (-> result :result :scenarios)))

(def ^:private login-steps
  [[:passed "login as alice +"]
   [:passed "I visit the login page"]
   [:passed "I should see the welcome message"]])

(deftest macros-run-in-an-outline-and-in-its-background
  (let [{:keys [result said junit]} (run-feature! (outline-feature "login as alice" "3"))]
    (testing "the plain scenario and both rows pass"
      (is (= 0 (:exit-code result)) said)
      (is (= {:passed 3 :failed 0} (select-keys (:counts result) [:passed :failed])) said))
    (testing "each row ran the Background macro, then its own call with its own value"
      (is (= [(conj login-steps [:passed "I should see the dashboard"])
              (into login-steps [[:passed "I have 1 items in my cart"]
                                 [:passed "top up by 2 +"]
                                 [:passed "I add 2 more items"]
                                 [:passed "I should have 3 items total"]])
              (into login-steps [[:passed "I have 4 items in my cart"]
                                 [:passed "top up by 3 +"]
                                 [:passed "I add 3 more items"]
                                 [:passed "I should have 7 items total"]])]
             (ran result))))
    (testing "the JUnit report names each row and its line"
      (is (str/includes? junit "<testcase name=\"plain\" classname=\"macros in outlines\" file=\"outline.feature\" line=\"6\"") junit)
      (is (str/includes? junit "<testcase name=\"a cart of 1\" classname=\"macros in outlines\" file=\"outline.feature\" line=\"16\"") junit)
      (is (str/includes? junit "<testcase name=\"a cart of 4\" classname=\"macros in outlines\" file=\"outline.feature\" line=\"17\"") junit)
      (is (str/includes? junit "+ [top up by 3 1/1] When I add 3 more items [passed]") junit))))

(deftest a-step-failing-inside-a-background-macro-fails-every-row
  (let [{:keys [result said junit]} (run-feature! (outline-feature "break things" "3"))]
    (is (= 1 (:exit-code result)) said)
    (is (= {:passed 0 :failed 3} (select-keys (:counts result) [:passed :failed])) said)
    (testing "each scenario stopped at the macro's second step; its own steps did not run"
      (doseq [steps (ran result)]
        (is (= [[:passed "corpus no-op"] [:failed "corpus fails deliberately"]]
               (subvec steps 1 3)))
        ;; the later macro's call line included (sl-xi1qu)
        (is (every? #(= :skipped (first %)) (subvec steps 3)))))
    (testing "the report names each row and says which macro, called where"
      (is (str/includes? junit "<testcase name=\"a cart of 1\"") junit)
      (is (str/includes? junit "<testcase name=\"a cart of 4\"") junit)
      (is (= 3 (count (re-seq #"via macro 'break things' called at feature line 4" junit))) junit))))

(deftest a-row-naming-no-macro-is-a-planning-error-for-that-row
  (let [{:keys [result said]} (run-feature! (outline-feature "login as alice" "9"))
        errors (-> result :diagnostics :macro-errors)]
    (is (= 2 (:exit-code result)) said)
    (is (= :planning-failed (:status result)))
    (is (= [:macro/undefined] (mapv :type errors)) "one error: the row with 9, not the row with 2")
    (is (= ["top up by 9"] (mapv :macro-key errors)))))
