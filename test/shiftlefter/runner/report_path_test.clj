(ns ^{:clj-kondo/config '{:linters {:unresolved-symbol
                                      {:exclude [(shiftlefter.runner.report-path-test/with-dir)]}}}}
  shiftlefter.runner.report-path-test
  "sl-ylf1 fold-in (Warden B10): a report that cannot be written where it
   is declared is a planning error, exit 2, naming the report, the flag or
   config key, the path and why — before setup.clj loads and before any
   :start. It was a passing run that exited 3 with the JVM's 'Not a
   directory', naming neither the path nor the report. Dry runs too (J1)."
  (:require [babashka.fs :as fs]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.runner.core :as rc]))

(defonce started (atom []))
(defn ^:export start! [label] (swap! started conj label))

(defn- project! [dir {:keys [setup? report]}]
  (spit (str (fs/path dir "shiftlefter.edn"))
        (pr-str (cond-> {:runner {:step-paths []}}
                  report (assoc-in [:runner :report] report))))
  (fs/create-dirs (fs/path dir "steps"))
  (fs/create-dirs (fs/path dir "features"))
  (spit (str (fs/path dir "steps" "s.clj"))
        "(ns report-path-steps (:require [shiftlefter.stepengine.registry :refer [defstep]]))
         (defstep #\"it passes\" [] nil)")
  (spit (str (fs/path dir "features" "a.feature"))
        "Feature: A\n  Scenario: Passes\n    Given it passes\n")
  (when setup?
    (spit (str (fs/path dir "setup.clj"))
          "(ns setup (:require [shiftlefter.runner.report-path-test :as t]))
           (def setups [{:label \"app\" :start (fn [_] (t/start! \"app\") {})
                         :features [\"features/a.feature\"]}])")))

(defn- run-sl! [dir extra]
  (let [err (java.io.StringWriter.)
        out (java.io.StringWriter.)
        result (binding [*out* out *err* err]
                 (rc/execute! (merge {:no-color true
                                      :paths [(str (fs/path dir "features"))]
                                      :config-path (str (fs/path dir "shiftlefter.edn"))
                                      :step-paths [(str (fs/path dir "steps"))]}
                                     extra)))]
    {:result result :err (str err) :out (str out)}))

(defmacro with-dir [[dir] & body]
  `(let [~dir (str (fs/canonicalize (fs/create-temp-dir {:prefix "sl-ylf1-paths-"})))]
     (try ~@body (finally (fs/delete-tree ~dir)))))

(deftest the-wardens-shape-a-junit-path-under-a-file-is-exit-2-before-any-start
  (with-dir [dir]
    (reset! started [])
    (project! dir {:setup? true})
    (spit (str (fs/path dir "out")) "a file")
    (let [junit (str (fs/path dir "out" "junit.xml"))
          {:keys [result err]} (run-sl! dir {:junit-xml junit})]
      (is (= 2 (:exit-code result)) err)
      (is (= :planning-failed (:status result)))
      (is (str/includes? err (str "Report path error: the JUnit report (--junit-xml) cannot be written to "
                                  junit ": " (fs/path dir "out") " is a file, not a directory"))
          err)
      (is (= [] @started) "no :start ran"))))

(deftest each-case-for-each-report-by-flag-and-by-config
  (with-dir [dir]
    (project! dir {})
    (let [a-file (str (fs/path dir "plain"))
          a-folder (str (fs/path dir "folder"))
          locked-folder (str (fs/path dir "locked"))
          locked-file (str (fs/path dir "locked-file.xml"))]
      (spit a-file "x")
      (fs/create-dirs a-folder)
      (fs/create-dirs locked-folder)
      (spit locked-file "x")
      (.setWritable (fs/file locked-folder) false)
      (.setWritable (fs/file locked-file) false)
      (try
        (doseq [[case-name path why]
                [["an existing folder" a-folder (str a-folder " is a directory")]
                 ["an unwritable file" locked-file (str locked-file " is not writable")]
                 ["under a file" (str a-file "/deep/r.out") (str a-file " is a file, not a directory")]
                 ["under an unwritable folder" (str locked-folder "/new/r.out") (str locked-folder " is not writable")]]
                [report flag label] [[:junit-xml "--junit-xml" "the JUnit report"]
                                     [:html "--html" "the HTML report"]]]
          (testing (str case-name ", " (name report) ", by flag")
            (let [{:keys [result err]} (run-sl! dir {report path})]
              (is (= 2 (:exit-code result)) err)
              (is (str/includes? err (str label " (" flag ") cannot be written to " path ": " why)) err)))
          (testing (str case-name ", " (name report) ", by config")
            (project! dir {:report {report path}})
            (let [{:keys [result err]} (run-sl! dir {})]
              (is (= 2 (:exit-code result)) err)
              (is (str/includes? err (str label " ([:runner :report " report "]) cannot be written to " path ": " why)) err))
            (project! dir {})))
        (finally
          (.setWritable (fs/file locked-folder) true)
          (.setWritable (fs/file locked-file) true))))))

(deftest both-reports-are-named-and-the-edn-summary-carries-them
  (with-dir [dir]
    (project! dir {})
    (spit (str (fs/path dir "out")) "a file")
    (let [{:keys [result out]} (run-sl! dir {:junit-xml (str (fs/path dir "out" "j.xml"))
                                          :html (str (fs/path dir "out" "r.html"))
                                          :edn true})
          summary (edn/read-string out)
          errs (get-in summary [:planning :errors])]
      (is (= 2 (:exit-code result)))
      (is (= [:report/unwritable-path :report/unwritable-path] (mapv :type errs)) (pr-str summary))
      (is (= [(str (fs/path dir "out" "j.xml")) (str (fs/path dir "out" "r.html"))] (mapv :path errs)))
      (is (str/includes? (:message (first errs)) "the JUnit report (--junit-xml)"))
      (is (str/includes? (:message (second errs)) "the HTML report (--html)")))))

(deftest a-dry-run-says-so-too
  (with-dir [dir]
    (project! dir {})
    (fs/create-dirs (fs/path dir "folder"))
    (let [{:keys [result err]} (run-sl! dir {:html (str (fs/path dir "folder")) :dry-run true})]
      (is (= 2 (:exit-code result)) err)
      (is (str/includes? err "is a directory")))))

(deftest a-writable-path-still-runs-and-its-folders-are-made
  (with-dir [dir]
    (project! dir {})
    (let [junit (str (fs/path dir "new" "deeper" "junit.xml"))
          {:keys [result err]} (run-sl! dir {:junit-xml junit})]
      (is (= 0 (:exit-code result)) err)
      (is (fs/exists? junit)))))
