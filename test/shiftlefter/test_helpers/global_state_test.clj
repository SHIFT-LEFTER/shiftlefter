(ns shiftlefter.test-helpers.global-state-test
  "sl-node — the process-wide step registry and intent cache are emptied
   before every test namespace (`shiftlefter.test-helpers`, wired in
   tests.edn). Two checks: the emptying empties both, and under kaocha the
   hook really fired for this namespace."
  (:require [babashka.fs :as fs]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.intent.state :as intent-state]
            [shiftlefter.stepengine.registry :as registry]
            [shiftlefter.test-helpers :as th]))

(defn- under-kaocha?
  "True when kaocha is running this test (its current-testable var is bound);
   false under plain clojure.test at a REPL, where no hook runs."
  []
  (boolean (some-> (resolve 'kaocha.testable/*current-testable*) deref)))

(deftest emptying-empties-both-stores
  (registry/register! (re-pattern "sl-node sentinel step")
                      (fn [] nil)
                      {:ns 'global-state-test :file "global_state_test.clj" :line 1})
  (intent-state/reload-intents! (str (fs/create-temp-dir)))
  (testing "both stores hold something"
    (is (seq (registry/all-stepdefs)))
    (is (intent-state/intents-loaded?)))
  (th/empty-global-state!)
  (testing "and then nothing"
    (is (empty? (registry/all-stepdefs)))
    (is (not (intent-state/intents-loaded?)))))

(deftest the-hook-emptied-the-stores-for-this-namespace
  (if-not (under-kaocha?)
    (is true "not under kaocha: no hook to check")
    (is (contains? @th/emptied-for :shiftlefter.test-helpers.global-state-test)
        "tests.edn no longer runs shiftlefter.test-helpers/pre-test for test namespaces")))
