(ns shiftlefter.runner.skipped-macro-call-test
  "sl-xi1qu, through a real run: a macro call that comes after a failed
   step never ran, so its line is reported skipped — in the JUnit
   transcript and in the scenario data the HTML page embeds — in a plain
   scenario and in a Scenario Outline row. The verdicts, the counts and the
   exit code are what they were."
  (:require [babashka.fs :as fs]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.runner.core :as rc]))

(def ^:private macros-ini
  (str "name = top up by 2\n"
       "description = adds two\n"
       "steps =\n"
       "  When I add 2 more items\n"))

(def ^:private feature
  (str "Feature: a call that never ran\n"
       "\n"
       "  Scenario: plain\n"
       "    Given corpus fails deliberately\n"
       "    When top up by 2 +\n"
       "\n"
       "  Scenario Outline: row <n>\n"
       "    Given corpus fails deliberately\n"
       "    When top up by <n> +\n"
       "\n"
       "    Examples:\n"
       "      | n |\n"
       "      | 2 |\n"
       "\n"
       "  Scenario: it ran\n"
       "    Given I have 1 items in my cart\n"
       "    When top up by 2 +\n"))

(defn- run-project []
  (let [dir (str (fs/create-temp-dir {:prefix "sl-skipped-macro-call-"}))
        junit (str (fs/path dir "junit.xml"))
        html (str (fs/path dir "report.html"))]
    (try
      (spit (str (fs/path dir "macros.ini")) macros-ini)
      (spit (str (fs/path dir "calls.feature")) feature)
      (spit (str (fs/path dir "shiftlefter.edn"))
            (pr-str {:runner {:macros {:enabled? true
                                       :registry-paths [(str (fs/path dir "macros.ini"))]}}}))
      (let [out (java.io.StringWriter.) err (java.io.StringWriter.)
            result (binding [*out* out *err* err]
                     (rc/execute! {:paths [(str (fs/path dir "calls.feature"))]
                                   :config-path (str (fs/path dir "shiftlefter.edn"))
                                   :step-paths ["test/fixtures/steps/"]
                                   :junit-xml junit :html html
                                   :no-color true :results-dir? false}))]
        {:result result :said (str out "\n" err) :junit (slurp junit) :html (slurp html)})
      (finally (fs/delete-tree dir)))))

(deftest a-macro-call-after-a-failed-step-is-reported-skipped
  (let [{:keys [result said junit html]} (run-project)
        by-name (into {} (map (juxt #(get-in % [:plan :plan/pickle :pickle/name])
                                    #(mapv (juxt (comp :step/text :step) :status) (:steps %))))
                      (-> result :result :scenarios))]
    (testing "verdicts, counts and exit code are unchanged"
      (is (= 1 (:exit-code result)) said)
      (is (= {:passed 1 :failed 2 :pending 0 :skipped 0}
             (select-keys (:counts result) [:passed :failed :pending :skipped])) said))
    (testing "the result data: the call line follows its steps"
      (doseq [scenario ["plain" "row 2"]]
        (is (= [["corpus fails deliberately" :failed]
                ["top up by 2 +" :skipped]
                ["I add 2 more items" :skipped]]
               (by-name scenario))))
      (is (= [["I have 1 items in my cart" :passed]
              ["top up by 2 +" :passed]
              ["I add 2 more items" :passed]]
             (by-name "it ran"))))
    (testing "the JUnit transcript"
      (is (= 2 (count (re-seq #"When top up by 2 \+ \[skipped\]" junit))) junit)
      (is (= 1 (count (re-seq #"When top up by 2 \+ \[passed\]" junit))) junit))
    (testing "the scenario data the HTML page embeds"
      (let [call-statuses (map second
                               (re-seq #":step-count 1\}\}, :binding nil, :status :(\w+)" html))]
        (is (= ["skipped" "skipped" "passed"] call-statuses)
            (str/join " " call-statuses))))))
