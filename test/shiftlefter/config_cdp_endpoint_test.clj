(ns shiftlefter.config-cdp-endpoint-test
  "`:cdp-endpoint` on an interface's :config at config load (sl-xh38): the
   Playwright backend attaches to a running Chromium or Electron app
   instead of launching a browser. The value's shape, the launch settings
   refused beside it, the specific refusal on the WebDriver backend, and a
   costume declared on an attached interface. No browser starts."
  (:require [clojure.spec.alpha :as s]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.adapters.playwright :as playwright]
            [shiftlefter.adapters.registry :as registry]
            [shiftlefter.config :as config]))

(def ^:private tables {:adapter-config-keys (registry/config-keys-by-adapter)
                       :adapter-opts (registry/adapter-opts-by-adapter)})

(defn- errors
  "Every config error for one :app interface with `adapter` and `cfg`."
  [adapter cfg]
  (:errors (config/normalize {:interfaces {:app {:type :web :adapter adapter :config cfg}}}
                             tables)))

(deftest the-endpoint-is-an-address-connect-over-cdp-takes
  (testing "the spec"
    (doseq [ok ["http://127.0.0.1:9222" "http://localhost:9333" "https://host.example:9222"
                "ws://127.0.0.1:9222/devtools/browser/0a1b2c3d" "wss://host.example/devtools/browser/x"]]
      (is (s/valid? :shiftlefter.adapters.config/cdp-endpoint ok) ok)
      (is (empty? (errors :playwright {:cdp-endpoint ok})) ok))
    (doseq [bad [9222 "9222" "127.0.0.1:9222" "localhost:9222" "" "http://" "ftp://127.0.0.1:9222"
                 "http://127.0.0.1:9222 " :http nil ["http://127.0.0.1:9222"]]]
      (is (not (s/valid? :shiftlefter.adapters.config/cdp-endpoint bad)) (pr-str bad))))
  (testing "a value that is not one is a planning error that names the path and the value, once"
    (doseq [bad [9222 "127.0.0.1:9222" nil]]
      (let [[e :as es] (errors :playwright {:cdp-endpoint bad})]
        (is (= [:config/invalid-interface-config] (mapv :type es)) (pr-str es))
        (is (= [:config :cdp-endpoint] (get-in e [:data :path])))
        (is (= :playwright (config/adapter-checked e)))
        (is (str/includes? (:message e) "[:interfaces :app :config :cdp-endpoint]"))
        (is (str/includes? (:message e) "http://127.0.0.1:9222") "it shows what one looks like")
        (is (str/ends-with? (:message e) (str "got: " (pr-str bad))))))))

(deftest it-is-one-of-the-keys-the-playwright-adapter-reads
  (is (contains? (get (registry/config-keys-by-adapter) :playwright) :cdp-endpoint))
  (is (not (contains? (get (registry/config-keys-by-adapter) :etaoin) :cdp-endpoint)))
  (testing "beside :members and :base-url it is a clean config"
    (is (empty? (errors :playwright {:cdp-endpoint "http://127.0.0.1:9222"
                                     :members :found
                                     :base-url "http://localhost:3000"})))
    (is (empty? (errors :playwright {:cdp-endpoint "http://127.0.0.1:9222" :adapter-opts {}})))))

(deftest launch-settings-beside-it-are-refused
  (let [endpoint "http://127.0.0.1:9222"]
    (testing "each of the four, alone"
      (doseq [[cfg path] [[{:headless false} [:config :headless]]
                          [{:headless true} [:config :headless]]
                          [{:adapter-opts {:headless false}} [:config :adapter-opts :headless]]
                          [{:adapter-opts {:channel "chrome"}} [:config :adapter-opts :channel]]
                          [{:adapter-opts {:browser-type :chromium}} [:config :adapter-opts :browser-type]]]]
        (let [[e :as es] (errors :playwright (assoc cfg :cdp-endpoint endpoint))]
          (is (= [:config/invalid-interface-config] (mapv :type es)) (pr-str cfg))
          (is (= path (get-in e [:data :path])))
          (is (= :playwright (config/adapter-checked e)))
          (is (str/includes? (:message e) "means nothing next to :cdp-endpoint"))
          (is (str/includes? (:message e) "already running"))
          (is (str/ends-with? (:message e) "remove it")))))
    (testing "all four at once: one error each, the interface's own key first"
      (let [es (errors :playwright {:cdp-endpoint endpoint :headless false
                                    :adapter-opts {:headless false :channel "chrome"
                                                   :browser-type :chromium}})]
        (is (= [[:config :headless]
                [:config :adapter-opts :browser-type]
                [:config :adapter-opts :channel]
                [:config :adapter-opts :headless]]
               (mapv #(get-in % [:data :path]) es)))))
    (testing "without :cdp-endpoint the same settings are a launch, and fine"
      (is (empty? (errors :playwright {:headless false
                                       :adapter-opts {:channel "chrome" :browser-type :chromium}}))))
    (testing "the factory holds the same rule for a config that was never loaded"
      (is (= [[:headless] [:adapter-opts :browser-type] [:adapter-opts :channel] [:adapter-opts :headless]]
             (playwright/attach-conflicts {:cdp-endpoint endpoint :headless true
                                           :adapter-opts {:headless true :channel "chrome"
                                                          :browser-type :firefox}})))
      (is (= [] (playwright/attach-conflicts {:cdp-endpoint endpoint :members :found})))
      (is (= [] (playwright/attach-conflicts {:headless true :adapter-opts {:channel "chrome"}}))
          "no endpoint, no conflict"))))

(deftest on-the-webdriver-backend-it-is-refused-in-its-own-words
  (let [[e :as es] (errors :etaoin {:cdp-endpoint "http://127.0.0.1:9222" :headless true})]
    (is (= [:config/unknown-interface-key] (mapv :type es))
        "one error for the key: the generic unknown-key message does not repeat it")
    (is (str/includes? (:message e) ":cdp-endpoint is Playwright-only; set :adapter :playwright"))
    (is (str/includes? (:message e) "Interface :app"))
    (is (= {:interface :app :adapter :etaoin :key :cdp-endpoint :where :config
            :adapter-checked :etaoin}
           (:data e))))
  (testing "another unknown key beside it still gets the generic message"
    (let [es (errors :etaoin {:cdp-endpoint "http://127.0.0.1:9222" :pruning :found})]
      (is (= #{:cdp-endpoint :pruning} (set (map #(get-in % [:data :key]) es))))
      (is (= 2 (count es)))))
  (testing "a project that supplies its own :etaoin through setup.clj reads its own keys"
    (is (empty? (config/drop-declared-adapter-errors
                 (errors :etaoin {:cdp-endpoint "http://127.0.0.1:9222"}) #{:etaoin}))))
  (testing "an adapter with no declared key set is not checked"
    (is (empty? (errors :my-own-adapter {:cdp-endpoint "http://127.0.0.1:9222"})))))

(deftest a-costume-on-an-attached-interface-is-refused
  (let [cfg (fn [web-config]
              {:interfaces {:app {:type :web :adapter :playwright :config web-config}}
               :costumes {:alice {:interface :app}}})
        errs (fn [web-config] (:errors (config/normalize (cfg web-config) tables)))]
    (let [[e :as es] (errs {:cdp-endpoint "http://127.0.0.1:9222"})]
      (is (= [:config/costume-on-attached-interface] (mapv :type es)))
      (is (= {:costume :alice :declared-interface :app} (:data e)))
      (is (str/includes? (:message e) "Costume :alice"))
      (is (str/includes? (:message e) ":cdp-endpoint")))
    (testing "the same costume on an interface that launches is fine"
      (is (empty? (errs {:headless true}))))))
