(ns shiftlefter.runner.crash-held-envelope-test
  "sl-jgnx (b), Warden B09 at the runner: under :max-parallel a scenario that
   ran to FAILED before the crash, but still sat in the plan-order release
   buffer behind an earlier scenario, appeared on no surface — not the
   JUnit, the HTML, stderr or the crash record — while the JUnit body said
   'crashed after the scenarios above completed'. Each surface now shows it.

   The order is held by promises, not sleeps alone: Early (plan 0) is in
   flight until the crash; Red (plan 1) fails at once and is buffered
   behind Early; KABOOM (plan 2) escapes only after Red has failed."
  (:require [babashka.fs :as fs]
            [clojure.string :as str]
            [clojure.test :refer [deftest is]]
            [shiftlefter.runner.core :as core]))

(def red-done
  "Delivered by Red's step as it fails; KABOOM waits on it."
  (atom (promise)))

(def ^:private steps-src
  "(ns held-envelope-steps
     (:require [shiftlefter.stepengine.registry :refer [defstep]]))
   (defstep #\"an early scenario that takes a while\" [] (Thread/sleep 1500) nil)
   (defstep #\"a scenario that fails at once\" []
     (deliver @shiftlefter.runner.crash-held-envelope-test/red-done true)
     (throw (ex-info \"the app answered wrong\" {})))
   (defstep #\"the crashing scenario\" []
     (deref @shiftlefter.runner.crash-held-envelope-test/red-done 5000 :timeout)
     (Thread/sleep 300)
     nil)")

(def ^:private feature-src
  "Feature: Held
  Scenario: Early
    Given an early scenario that takes a while

  Scenario: Red
    Given a scenario that fails at once

  Scenario: KABOOM
    Given the crashing scenario
")

(deftest a-scenario-that-finished-before-the-crash-is-on-every-surface
  (reset! red-done (promise))
  (let [dir (str (fs/create-temp-dir {:prefix "sl-jgnx-"}))]
    (try
      (spit (str (fs/path dir "shiftlefter.edn")) (pr-str {:runner {:step-paths []}}))
      (fs/create-dirs (fs/path dir "steps"))
      (fs/create-dirs (fs/path dir "features"))
      (spit (str (fs/path dir "steps" "held.clj")) steps-src)
      (spit (str (fs/path dir "features" "held.feature")) feature-src)
      (let [junit (str (fs/path dir "junit.xml"))
            html (str (fs/path dir "report.html"))
            err (java.io.StringWriter.)
            result (binding [*out* (java.io.StringWriter.) *err* err]
                     (core/execute! {:no-color true
                                     :paths [(str (fs/path dir "features"))]
                                     :config-path (str (fs/path dir "shiftlefter.edn"))
                                     :step-paths [(str (fs/path dir "steps"))]
                                     :max-parallel 3
                                     :internal-scenario-crash-on "KABOOM@after-steps"
                                     :junit-xml junit
                                     :html html}))
            red (some #(when (= "Red" (get-in % [:scenario :name])) %)
                      (get-in result [:error :completed-unreported]))]
        (is (= 3 (:exit-code result)))
        (is (= :failed (:status red)) "the crash record names Red and its verdict")
        (is (str/includes? (str err) "finished before the crash: Red") "stderr says so")
        (let [xml (slurp junit)]
          (is (str/includes? xml "name=\"Red\"") "Red is a JUnit testcase")
          (is (str/includes? xml "sl-crash")))
        (is (str/includes? (slurp html) ":pickle/name \"Red\"") "Red is in the HTML island"))
      (finally (fs/delete-tree dir)))))
