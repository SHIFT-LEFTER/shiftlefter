(ns shiftlefter.runner.crash-before-stop-test
  "sl-ylf1 (Warden B10): under setup.clj, a crash OUTSIDE the scenario
   machinery ran the group's :stop before any crash record was written —
   the crash page was not on disk and no 'Runner crash recorded:' block had
   printed when :stop ran. sl-vkrq promises the record FIRST, before any
   clean-up begins; this pins it on that route.

   The Warden's route, no stubs: the group's :start puts a regular FILE
   where the JUnit report's folder will be. Planning passes (nothing is in
   the way yet); the run-end JUnit write then fails with 'Not a
   directory' — a throw from no scenario."
  (:require [babashka.fs :as fs]
            [clojure.string :as str]
            [clojure.test :refer [deftest is]]
            [shiftlefter.runner.core :as rc]))

(defonce seen-at-stop (atom nil))

(defn ^:export block-junit-folder!
  "Called from the group's :start: a regular file where the folder goes."
  [dir]
  (spit (str (fs/path dir "out")) "a file, not a folder"))

(defn ^:export stop!
  "Called from the group's :stop: what was on disk at that moment."
  [dir]
  (let [html (fs/file (fs/path dir "report.html"))]
    (reset! seen-at-stop
            {:html-crashed? (and (.exists html)
                                 (str/includes? (slurp html) ":status :crashed"))})
    (binding [*out* *err*] (println "STOP RAN"))))

(defn- setup-src [dir]
  (str "(ns setup (:require [shiftlefter.runner.crash-before-stop-test :as t]))
        (def setups
          [{:label \"app\"
            :start (fn [_] (t/block-junit-folder! " (pr-str dir) ")
                     {:stop (fn [] (t/stop! " (pr-str dir) "))})
            :features [\"features/a.feature\"]}])"))

(deftest the-crash-record-is-written-before-the-groups-stop
  (reset! seen-at-stop nil)
  (let [dir (str (fs/create-temp-dir {:prefix "sl-ylf1-"}))]
    (try
      (spit (str (fs/path dir "shiftlefter.edn")) (pr-str {:runner {:step-paths []}}))
      (fs/create-dirs (fs/path dir "steps"))
      (fs/create-dirs (fs/path dir "features"))
      (spit (str (fs/path dir "steps" "s.clj"))
            "(ns ylf1-steps (:require [shiftlefter.stepengine.registry :refer [defstep]]))
             (defstep #\"it passes\" [] nil)")
      (spit (str (fs/path dir "features" "a.feature"))
            "Feature: A\n  Scenario: Passes\n    Given it passes\n")
      (spit (str (fs/path dir "setup.clj")) (setup-src dir))
      (let [err (java.io.StringWriter.)
            result (binding [*out* (java.io.StringWriter.) *err* err]
                     (rc/execute! {:no-color true
                                   :paths [(str (fs/path dir "features"))]
                                   :config-path (str (fs/path dir "shiftlefter.edn"))
                                   :step-paths [(str (fs/path dir "steps"))]
                                   :junit-xml (str (fs/path dir "out" "junit.xml"))
                                   :html (str (fs/path dir "report.html"))}))
            err (str err)
            recorded-at (str/index-of err "Runner crash recorded:")
            stop-at (str/index-of err "STOP RAN")]
        (is (= 3 (:exit-code result)) err)
        (is (some? stop-at) ":stop ran")
        (is (:html-crashed? @seen-at-stop)
            "the crash page was on disk when :stop ran")
        (is (and recorded-at stop-at (< recorded-at stop-at))
            "'Runner crash recorded:' printed before :stop ran")
        (is (= 1 (count (re-seq #"Runner crash recorded:" err)))
            "recorded once")
        (is (str/includes? err "Runner crash:") "the epilogue still reports"))
      (finally (fs/delete-tree dir)))))
