(ns shiftlefter.runner.driver-dump-test
  "sl-u5gg, the three routes at the runner seam (the error_class_test idiom):
   a stepdef hands the step loop the COMPOSED boundary error built from the
   real etaoin dump (the sl-6qf6 fixture), once directly (route a: the raw
   ex-data capture) and once through a poll (route b: the timeout's
   :last-error). Every visible surface shows the composed line and no
   `:driver` / `:stacktrace`; the `--edn` stream, read back with
   edn/read-string (Tower F4), carries the whole map under :raw. Route c (the
   cleanup warning) is pinned at its source, the adapter's close-browser."
  (:require [babashka.fs :as fs]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [etaoin.api :as eta]
            [shiftlefter.adapters.etaoin :as eta-adapter]
            [shiftlefter.runner.core :as core]))

(defn- with-temp-project [f]
  (let [dir (str (fs/create-temp-dir {:prefix "sl-driver-dump-test-"}))]
    (try (f dir) (finally (fs/delete-tree dir)))))

(defn- spit-file [dir relative content]
  (let [target (fs/path dir relative)]
    (fs/create-dirs (fs/parent target))
    (spit (str target) content)
    (str target)))

(defn- run-captured [opts]
  (let [out (java.io.StringWriter.)
        err (java.io.StringWriter.)
        result (binding [*out* out *err* err]
                 (core/execute! (merge {:no-color true} opts)))]
    {:result result :out (str out) :err (str err)}))

(def ^:private fixture-path
  (str (fs/absolutize "test/fixtures/browser/refused-navigation-ex-data.edn")))

(def ^:private steps-src
  (str "(ns u5gg-steps
     (:require [clojure.edn :as edn]
               [shiftlefter.browser.errors :as errors]
               [shiftlefter.step :as step]
               [shiftlefter.stepdefs.browser :as sb]
               [shiftlefter.stepengine.registry :refer [defstep]]))
   (def dump (edn/read-string (slurp " (pr-str fixture-path) ")))
   (defn driver-throws! []
     ;; what an adapter method does: the driver's slingshot throw, under the
     ;; boundary; then the stepdef seam's `naming` (sl-yk3l) puts the step's
     ;; reference string on it, as every real site does
     (sb/naming \"Login.submit\"
       (errors/at-boundary :click! {:id \"nope\"}
         (fn [] (throw (ex-info (str \"throw+: \" (pr-str dump)) dump))))))
   (defstep #\"a driver failure\" [] (driver-throws!))
   (defstep #\"a poll over a driver failure\" [ctx]
     (step/poll-until ctx (fn [] (driver-throws!))
       {:deadline-ms 60 :interval-ms 10
        :retry-error? #(= :etaoin/http-error (:type (ex-data %)))})
     ctx)"))

(defn- project! [dir feature]
  (spit-file dir "shiftlefter.edn" (pr-str {:runner {:step-paths []}}))
  (spit-file dir "steps/u5gg.clj" steps-src)
  (spit-file dir "features/f.feature" feature))

(defn- base-opts [dir]
  {:paths [(str (fs/path dir "features" "f.feature"))]
   :config-path (str (fs/path dir "shiftlefter.edn"))
   :step-paths [(str (fs/path dir "steps"))]})

(defn- count-of [s sub] (count (re-seq (re-pattern (java.util.regex.Pattern/quote sub)) s)))

(def ^:private composed-line
  ;; sl-yk3l: the step's reference string first, the adapter's resolved
  ;; target beside it (a symbolic ref never collapses into the locator).
  "click! Login.submit ({:id \"nope\"}) — unknown error: net::ERR_CONNECTION_REFUSED")

(deftest route-a-unclassified-driver-failure
  (with-temp-project
    (fn [dir]
      (project! dir "Feature: F\n  Scenario: S\n    Given a driver failure\n")
      (testing "console: the composed line, no driver dump anywhere (P3)"
        (let [{:keys [out err result]} (run-captured (base-opts dir))
              text (str out err)]
          (is (= 1 (:exit-code result)))
          (is (str/includes? text (str "Error: " composed-line)))
          (is (not (str/includes? text "throw+")))
          (is (not (str/includes? text ":driver")) "no launch config on the console")
          (is (not (str/includes? text ":stacktrace")) "no native frames on the console")
          (is (not (str/includes? text ":raw")))
          (is (str/includes? text "Data: ") "the trimmed data line is still there")))
      (testing "--edn: read back, the whole map rides under :raw exactly once"
        (let [{:keys [out]} (run-captured (assoc (base-opts dir) :edn true))
              summary (edn/read-string out)
              step (-> summary :failures first)
              raw (-> step :error :data :raw)]
          (is (map? summary) "the stream is one readable EDN form (F4)")
          (is (= composed-line (-> step :error :message)))
          (is (= :etaoin/http-error (-> step :error :data :type)))
          (is (= "Login.submit" (-> step :error :data :ref)) "the reference string rides the data too (sl-yk3l)")
          (is (map? raw))
          (is (contains? raw :driver))
          (is (string? (get-in raw [:response :value :stacktrace])))
          (is (= 1 (count-of out ":stacktrace")) "the native frames once, under :raw")
          (is (= 1 (count-of out ":driver ")) "the launch config once, under :raw")
          (is (not (contains? (-> step :error :data) :driver)) "and not at the top level"))))))

(deftest route-b-poll-timeout-last-error
  (with-temp-project
    (fn [dir]
      (project! dir "Feature: F\n  Scenario: S\n    Given a poll over a driver failure\n")
      (testing "console: the timeout names the composed last error, no dump (P3)"
        (let [{:keys [out err result]} (run-captured (base-opts dir))
              text (str out err)]
          (is (= 1 (:exit-code result)))
          (is (str/includes? text (str "Last error: " composed-line)))
          (is (not (str/includes? text "throw+")))
          (is (not (str/includes? text ":driver")))
          (is (not (str/includes? text ":stacktrace")))
          (is (not (str/includes? text ":raw")))))
      (testing "--edn: [:last-error :raw] is the whole map, :data stays bounded and raw-free"
        (let [{:keys [out]} (run-captured (assoc (base-opts dir) :edn true))
              summary (edn/read-string out)
              step (-> summary :failures first)
              last-error (-> step :error :data :last-error)]
          (is (map? summary))
          (is (= :step/poll-timeout (-> step :error :data :type)))
          (is (= composed-line (:message last-error)))
          (is (= :etaoin/http-error (:type last-error)))
          (is (= "Login.submit" (-> last-error :data :ref)) "every attempt carried the ref, so the last one does (sl-yk3l)")
          (is (map? (:raw last-error)) "lifted out whole (F3 placement)")
          (is (contains? (:raw last-error) :driver))
          (is (string? (get-in last-error [:raw :response :value :stacktrace])))
          (is (not (contains? (:data last-error) :raw)))
          (is (not (contains? (:data last-error) :driver)))
          (is (= 1 (count-of out ":stacktrace")))
          (is (= 1 (count-of out ":driver "))))))))

(deftest route-c-cleanup-failure-composes-at-the-adapter
  ;; The cleanup warning's message is whatever the adapter's close-browser
  ;; returns; a driver that dies at quit used to hand it slingshot's whole-map
  ;; message. Now: the composed line, the map under :raw.
  (let [dump (edn/read-string (slurp fixture-path))]
    (with-redefs [eta/quit (fn [_] (throw (ex-info (str "throw+: " (pr-str dump)) dump)))]
      (let [{:keys [error]} (eta-adapter/close-browser {:etaoin-driver {:session "s"}})]
        (is (= :adapter/cleanup-failed (:type error)))
        (is (= "quit — unknown error: net::ERR_CONNECTION_REFUSED" (:message error)))
        (is (not (str/includes? (:message error) "throw+")))
        (is (not (str/includes? (:message error) ":driver")))
        (is (= dump (:raw error)) "the whole map, for the EDN :cleanup-failures record")))
    (testing "a non-driver failure at quit keeps its own message, no :raw"
      (with-redefs [eta/quit (fn [_] (throw (IllegalStateException. "already closed")))]
        (let [{:keys [error]} (eta-adapter/close-browser {:etaoin-driver {:session "s"}})]
          (is (= "already closed" (:message error)))
          (is (not (contains? error :raw))))))))
