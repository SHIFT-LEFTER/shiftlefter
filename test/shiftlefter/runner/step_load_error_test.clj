(ns shiftlefter.runner.step-load-error-test
  "sl-35tc (Warden pass 3, A30): a step file that fails to compile printed
   only the compiler's wrapper line, `Syntax error compiling at (…:2:26).`,
   and never `Unable to resolve symbol` — the loss sl-csqs and sl-b6eb
   fixed for setup.clj and hooks.clj, left in the commonest user Clojure
   file. One builder now (`cause-chain/load-error`); the console line and
   the EDN planning block both carry the cause."
  (:require [babashka.fs :as fs]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.runner.core :as rc]))

(defn- run-captured [opts]
  (let [out (java.io.StringWriter.)
        err (java.io.StringWriter.)
        result (binding [*out* out *err* err] (rc/execute! opts))]
    {:result result :out (str out) :err (str err)}))

(deftest a-step-file-compile-error-names-the-cause
  (let [dir (str (fs/create-temp-dir {:prefix "sl-step-load-"}))
        steps (str (fs/path dir "steps"))]
    (try
      (fs/create-dirs steps)
      (spit (str (fs/path steps "s.clj"))
            "(ns broken-steps (:require [shiftlefter.stepengine.registry :refer [defstep]]))\n(defstep #\"a step\" [] (undefined-fn 1))\n")
      (spit (str (fs/path dir "p.feature")) "Feature: P\n  Scenario: s\n    Given a step\n")
      (let [opts {:paths [(str (fs/path dir "p.feature"))] :step-paths [steps] :no-color true}]
        (testing "the console"
          (let [{:keys [result err]} (run-captured opts)]
            (is (= 2 (:exit-code result)))
            (is (str/includes? err "Failed to load s.clj: Syntax error compiling") err)
            (is (str/includes? err "caused by: java.lang.RuntimeException: Unable to resolve symbol: undefined-fn") err)))
        (testing "the EDN planning block"
          (let [{:keys [out]} (run-captured (assoc opts :edn true))
                summary (edn/read-string out)
                file-err (first (filter :path (get-in summary [:planning :errors])))]
            (is (str/includes? (str (:message file-err)) "Unable to resolve symbol: undefined-fn")
                (pr-str (:planning summary)))
            (is (str/ends-with? (str (:path file-err)) "s.clj")))))
      (finally (fs/delete-tree dir)))))
