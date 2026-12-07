(ns shiftlefter.stepengine.factory-throw-test
  "sl-1xen (Warden pass 3, B11): a project adapter whose :factory THROWS
   was a runner crash (exit 3), where a returned {:error} is that
   scenario's failed provisioning (exit 4); and under parallel provisioning
   across interfaces, the sibling that did come up was never cleaned.
   `registry/create-capability` catches the throw now."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing use-fixtures]]
            [shiftlefter.adapters.registry :as registry]
            [shiftlefter.stepengine.exec :as exec]
            [shiftlefter.stepengine.exec-test :as et]
            [shiftlefter.stepengine.exec.abort :as abort]
            [shiftlefter.test-helpers.adapter-registry :as mock]))

(use-fixtures :each (fn [f] (abort/begin-run!) (try (f) (finally (abort/end-run!)))))

(defn- throwing-factory [_config]
  (throw (IllegalStateException. "the project's factory broke")))

(deftest a-throwing-factory-is-an-error-not-a-crash
  (testing "create-capability hands back the throw as {:error}"
    (let [r (registry/create-capability :boom {} (mock/registry {:boom {:factory throwing-factory}}))]
      (is (= :adapter/factory-threw (get-in r [:error :type])))
      (is (str/includes? (get-in r [:error :message])
                         ":boom :factory threw: java.lang.IllegalStateException: the project's factory broke")))))

(deftest the-sibling-that-came-up-is-cleaned
  (let [events (atom [])
        step (fn [iface]
               (et/make-bound-step-with-svo (fn [ctx] ctx) 1 []
                                            {:subject :alice :verb :see :object nil :interface iface}))
        plan (et/make-plan [(step :web) (step :sms)])
        result (exec/execute-suite [plan]
                                   {:interfaces (mock/interfaces {:web {:adapter :ok-web}
                                                                  :sms {:adapter :boom}})
                                    :adapter-registry (mock/registry {:ok-web {:events events}
                                                                      :boom {:factory throwing-factory}})})
        sc (first (:scenarios result (:results result)))]
    (is (some? result) "the suite returned: no runner crash")
    (is (= :error (:status sc)) (pr-str (dissoc sc :plan)))
    (is (str/includes? (str (get-in sc [:error :message])) "the project's factory broke")
        (pr-str (:error sc)))
    (is (= 1 (count (filter #(= [:cleanup :ok-web] %) @events)))
        (str "the sibling's capability was closed once: " (pr-str @events)))))
