(ns shiftlefter.runner.step-delay-test
  "sl-pc58: demo pacing from the outside in — the --step-delay flag and its
   parser, the [:runner :step-delay-ms] config key (spec, did-you-mean,
   planning error), precedence (the flag wins, 0ms included), the stamps
   on a paced run (EDN :run/step-delay-ms, the console line, run-ctx for
   the HTML header, the JUnit property) and their absence unpaced, and the
   warm daemon's path: the same argv reaches the same pause.

   The engine half (where the pause lands, durations, stops) is
   stepengine/exec_step_delay_test."
  (:require [babashka.fs :as fs]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [clojure.tools.cli :refer [parse-opts]]
            [shiftlefter.config :as config]
            [shiftlefter.core :as core]
            [shiftlefter.daemon :as daemon]
            [shiftlefter.runner.core :as rc]
            [shiftlefter.stepengine.exec.step-loop :as step-loop]))

(def ^:private step-paths ["test/fixtures/steps/"])
(def ^:private basic ["test/fixtures/features/basic.feature"])

(defn- run-captured [opts]
  (let [out (java.io.StringWriter.)
        err (java.io.StringWriter.)
        result (binding [*out* out *err* err]
                 (rc/execute! (merge {:no-color true} opts)))]
    {:result result :out (str out) :err (str err)}))

(defn- summaries [out]
  (let [rdr (java.io.PushbackReader. (java.io.StringReader. out))]
    (loop [acc []]
      (let [form (edn/read {:eof ::eof} rdr)]
        (if (= ::eof form) acc (recur (cond-> acc (:run/exit-code form) (conj form))))))))

(defmacro ^:private counting-pauses
  "Run body with pause! replaced by a recorder of its ms into `log`."
  [log & body]
  `(with-redefs [step-loop/pause! (fn [ms# _t#] (swap! ~log conj ms#) nil)]
     ~@body))

(defn- with-config [runner-extra f]
  (let [dir (str (fs/create-temp-dir {:prefix "sl-step-delay-test-"}))
        cfg (str (fs/path dir "shiftlefter.edn"))]
    (try
      (spit cfg (pr-str {:runner (merge {:step-paths []} runner-extra)}))
      (f cfg dir)
      (finally (fs/delete-tree dir)))))

;; -----------------------------------------------------------------------------
;; The flag
;; -----------------------------------------------------------------------------

(deftest the-flag-takes-a-duration-with-its-unit
  (testing "parse-step-delay"
    (doseq [[in ms] [["800ms" 800] ["2s" 2000] ["0ms" 0] ["0s" 0] [" 300ms " 300]]]
      (is (= ms (config/parse-step-delay in)) in))
    (doseq [bad ["800" "-5ms" "1.5s" "fast" "" "ms" "800 ms" "5m" "1000000000ms"]]
      (is (nil? (config/parse-step-delay bad)) (pr-str bad))))
  (testing "the CLI refuses a bare number, with the message"
    (is (= 800 (get-in (parse-opts ["--step-delay" "800ms" "f.feature"] core/cli-options)
                       [:options :step-delay])))
    (let [{:keys [errors]} (parse-opts ["--step-delay" "800" "f.feature"] core/cli-options)]
      (is (= 1 (count errors)))
      (is (str/includes? (first errors) "must be a duration like 800ms or 2s"))))
  (testing "run-cmd hands it to execute! as :step-delay-ms, 0 included"
    (let [captured (atom nil)]
      (with-redefs [rc/execute! (fn [opts] (reset! captured opts) {:exit-code 0})]
        (core/run-cmd ["f.feature"] {:step-delay 800})
        (is (= 800 (:step-delay-ms @captured)))
        (core/run-cmd ["f.feature"] {:step-delay 0})
        (is (= 0 (:step-delay-ms @captured)) "0ms reaches the runner: it turns a configured pace off")
        (core/run-cmd ["f.feature"] {})
        (is (not (contains? @captured :step-delay-ms)))))))

;; -----------------------------------------------------------------------------
;; The config key
;; -----------------------------------------------------------------------------

(deftest the-config-key
  (testing "spec: a non-negative integer"
    (doseq [ok [0 1 800]]
      (is (empty? (filter #(= :config/invalid-value (:type %))
                          (:errors (config/normalize
                                    (merge config/default-config
                                           {:runner {:step-paths [] :allow-pending? false
                                                     :step-delay-ms ok}})))))
          (str ok)))
    (doseq [bad [-1 1.5 "800ms" :fast]]
      (let [es (filter #(= :config/invalid-value (:type %))
                       (:errors (config/normalize
                                 (merge config/default-config
                                        {:runner {:step-paths [] :allow-pending? false
                                                  :step-delay-ms bad}}))))]
        (is (= [[:runner :step-delay-ms]] (mapv (comp :path :data) es)) (pr-str bad))
        (is (str/includes? (:message (first es)) "must be a non-negative integer")))))
  (testing "a top-level :step-delay-ms gets the did-you-mean"
    (let [[w] (config/top-level-key-errors (merge config/default-config {:step-delay-ms 800}))]
      (is (= :config/misplaced-key (:type w)))
      (is (= [:runner :step-delay-ms] (:suggested-path w)))))
  (testing "a bad config value stops the run at planning, exit 2"
    (with-config {:step-delay-ms -5}
      (fn [cfg _]
        (let [{:keys [result err]} (run-captured {:paths basic :step-paths step-paths
                                                  :config-path cfg})]
          (is (= 2 (:exit-code result)))
          (is (str/includes? err "[:runner :step-delay-ms]"))))))
  (testing "a bad programmatic opt is an option error, exit 2"
    (let [{:keys [result err]} (run-captured {:paths basic :step-paths step-paths
                                              :step-delay-ms -5})]
      (is (= 2 (:exit-code result)))
      (is (str/includes? err "Invalid :step-delay-ms -5")))))

;; -----------------------------------------------------------------------------
;; Precedence and stamps
;; -----------------------------------------------------------------------------

(deftest precedence-flag-wins-zero-included
  (with-config {:step-delay-ms 40}
    (fn [cfg _]
      (testing "config alone paces every step"
        (let [log (atom [])]
          (counting-pauses log (run-captured {:paths basic :step-paths step-paths :config-path cfg}))
          (is (= [40 40 40] @log))))
      (testing "the flag wins as a whole value"
        (let [log (atom [])]
          (counting-pauses log (run-captured {:paths basic :step-paths step-paths :config-path cfg
                                              :step-delay-ms 70}))
          (is (= [70 70 70] @log))))
      (testing "--step-delay 0ms turns the configured pace off"
        (let [log (atom [])
              {:keys [out]} (counting-pauses log (run-captured {:paths basic :step-paths step-paths
                                                                :config-path cfg :step-delay-ms 0
                                                                :edn true}))]
          (is (= [] @log))
          (is (not (contains? (first (summaries out)) :run/step-delay-ms)))))
      (testing "a dry run runs no step and is never paced or stamped"
        (let [log (atom [])
              {:keys [out]} (counting-pauses log (run-captured {:paths basic :step-paths step-paths
                                                                :config-path cfg :dry-run true
                                                                :edn true}))]
          (is (= [] @log))
          (is (not (contains? (first (summaries out)) :run/step-delay-ms))))))))

(deftest a-paced-run-says-so-everywhere
  (let [dir (str (fs/create-temp-dir {:prefix "sl-step-delay-stamps-"}))
        html (str (fs/path dir "r.html"))
        junit (str (fs/path dir "r.xml"))]
    (try
      (testing "paced"
        (let [{:keys [out]} (run-captured {:paths basic :step-paths step-paths :edn true
                                           :step-delay-ms 20 :html html :junit-xml junit})]
          (is (= 20 (:run/step-delay-ms (first (summaries out)))) "the EDN record")
          (is (str/includes? (slurp html) ":step-delay-ms 20") "run-ctx in the HTML island")
          (is (str/includes? (slurp junit) "name=\"shiftlefter.step-delay-ms\" value=\"20\"")
              "the JUnit property")))
      (testing "the console line"
        (let [{:keys [err]} (run-captured {:paths basic :step-paths step-paths :step-delay-ms 20})]
          (is (str/includes? err "paced: 20 ms after each step"))))
      (testing "unpaced: no stamp anywhere"
        (let [{:keys [out]} (run-captured {:paths basic :step-paths step-paths :edn true
                                           :html html :junit-xml junit})
              {:keys [err]} (run-captured {:paths basic :step-paths step-paths})]
          (is (not (contains? (first (summaries out)) :run/step-delay-ms)))
          (is (not (re-find #":step-delay-ms \d" (slurp html)))
              "no run-ctx key in the island (report.js itself names the key)")
          (is (not (str/includes? (slurp junit) "step-delay-ms")))
          (is (not (str/includes? err "paced")))))
      (finally (fs/delete-tree dir)))))

;; -----------------------------------------------------------------------------
;; The warm daemon (Tower's GO condition 1)
;; -----------------------------------------------------------------------------

(deftest the-daemon-path-reaches-the-pause
  ;; dispatch! is the daemon's whole request handler: it runs the cold CLI's
  ;; core/dispatch on the forwarded argv. Driving it end to end (no
  ;; execute! stub) shows both the flag and the config key reach the pause
  ;; in a daemon-dispatched run, and the record is stamped.
  (let [cwd (str (fs/absolutize "."))
        warm (fn [argv]
               (let [out (java.io.StringWriter.) err (java.io.StringWriter.)]
                 (binding [*out* out *err* err]
                   {:ret (daemon/dispatch! {:argv argv :cwd cwd}) :out (str out)})))]
    (testing "--step-delay through the daemon"
      (let [log (atom [])
            {:keys [ret out]} (counting-pauses log
                                (warm ["run" (first basic) "--step-paths" (first step-paths)
                                       "--step-delay" "30ms" "--edn"]))]
        (is (= {:exit 0} ret))
        (is (= [30 30 30] @log))
        (is (= 30 (:run/step-delay-ms (first (summaries out)))))))
    (testing "the config key through the daemon"
      (with-config {:step-delay-ms 45}
        (fn [cfg _]
          (let [log (atom [])
                {:keys [ret]} (counting-pauses log
                                (warm ["run" (first basic) "--step-paths" (first step-paths)
                                       "-c" cfg]))]
            (is (= {:exit 0} ret))
            (is (= [45 45 45] @log))))))
    (testing "a bare number through the daemon is the same usage error as cold"
      (let [argv ["run" (first basic) "--step-delay" "800"]
            cold (binding [*out* (java.io.StringWriter.) *err* (java.io.StringWriter.)]
                   (core/dispatch argv))]
        (is (= 2 cold))
        (is (= {:exit cold} (:ret (warm argv))))))))
