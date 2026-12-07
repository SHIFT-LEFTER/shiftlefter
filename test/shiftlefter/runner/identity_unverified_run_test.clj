(ns shiftlefter.runner.identity-unverified-run-test
  "sl-mons, the run-level pin (Tower 11-21 12:37): at `:identity-drift
   :error` an identity read that can never be made fails its step as an
   OBSERVATION — through a real `execute!`, the scenario reads `:error`
   and the run exits 4 (a measurement not made, never a finding that the
   element is wrong). The docs promise exactly this; the pin keeps them
   true. A fake browser stands in for the driver: every element op works,
   and the identity read answers `:unverified` (or, in the control, the
   declared pair)."
  (:require [babashka.fs :as fs]
            [clojure.test :refer [deftest is]]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.runner.core :as rc]
            [shiftlefter.test-helpers.adapter-registry :as mock]))

(defn- fake-browser [calls identity-answer]
  #_{:clj-kondo/ignore [:missing-protocol-method]}
  (reify bp/IBrowser
    (open-to! [this url] (swap! calls conj [:open-to! url]) this)
    (click! [this loc] (swap! calls conj [:click! loc]) this)
    (visible? [_ _loc] true)
    (element-count [_ _loc] 1)
    (query-all [_ _scope _loc] [{:el :e}])
    (query-all-pruned [_ _scope _loc _b] [{:el :e}])
    (computed-identity [_ loc _declared] (swap! calls conj [:computed-identity loc]) identity-answer)))

(defn- spit-file [dir rel content]
  (let [target (fs/path dir rel)]
    (fs/create-dirs (fs/parent target))
    (spit (str target) content)))

(defn- run-project! [identity-answer]
  (let [dir (str (fs/create-temp-dir {:prefix "sl-identity-run"}))
        calls (atom [])]
    (try
      (spit-file dir "sl/shiftlefter.edn"
                 (pr-str {:interfaces {:web {:type :web :adapter :fakeweb :config {:base-url "http://fake"}}}
                          :glossaries {:subjects "glossary/subjects.edn" :intents "glossary/intents"}
                          :timing {:deadline-ms 300 :interval-ms 50}
                          :enforcement {:identity-drift :error}}))
      (spit-file dir "sl/glossary/subjects.edn"
                 (pr-str {:subjects {:user {:desc "A shopper" :instances [:alice]}}}))
      (spit-file dir "sl/glossary/intents/checkout.edn"
                 (pr-str {:intent "Checkout"
                          :elements {:submit {:bindings {:web {:css "#submit"}}
                                              :role "button" :name "Place order"}}}))
      (spit-file dir "sl/features/checkout.feature"
                 "Feature: Checkout\n  Scenario: Place the order\n    When :user/alice clicks Checkout.submit\n")
      (let [registry (mock/registry {:fakeweb {:impl-key :browser
                                               :factory (fn [_] {:ok {:browser (fake-browser calls identity-answer)}})
                                               :provides [:shiftlefter.browser.protocol/IBrowser]}})
            out (java.io.StringWriter.) err (java.io.StringWriter.)
            result (binding [*out* out *err* err]
                     (rc/execute! {:no-color true :results-dir? false
                                   :paths [(str dir "/sl/features/")]
                                   :config-path (str dir "/sl/shiftlefter.edn")
                                   :adapter-registry registry}))]
        {:result result :calls @calls :err (str err)})
      (finally (fs/delete-tree dir)))))

(defn- scenario-of [result]
  (or (first (get-in result [:result :scenarios]))
      (first (get-in result [:scenarios]))
      (first (mapcat #(get-in % [:result :scenarios]) (:groups result)))))

(deftest an-unverified-read-at-error-reads-error-and-exits-4
  (let [{:keys [result calls err]} (run-project! {:outcome :unverified :reason "element stale at read time"})
        scenario (scenario-of result)]
    (is (= 4 (:exit-code result)) err)
    (is (= :error (:status scenario)) (pr-str (select-keys scenario [:status :error])))
    (is (= :identity/unverified (get-in scenario [:error :data :type])) (pr-str (:error scenario)))
    (is (= :observation (get-in scenario [:error :error/class])) (pr-str (:error scenario)))
    (is (> (count (filter #(= :computed-identity (first %)) calls)) 1) "the read polled before failing")
    (is (not-any? #(= :click! (first %)) calls) "the op never ran")))

(deftest the-control-a-confirmed-read-at-error-passes
  (let [{:keys [result calls err]} (run-project! {:outcome :read :role "button" :name "Place order"})]
    (is (= 0 (:exit-code result)) err)
    (is (some #(= :click! (first %)) calls))))
