(ns shiftlefter.webdriver.etaoin.pruned-query-test
  "sl-8c3l on the WebDriver adapter, no browser: the pruned query is still ONE
   js-execute per hop (Tower pin 4 — the round-trip count asserted on Etaoin,
   not only on the Playwright tnx seam), the script receives the candidate and
   the boundary SET as JSON (any locator kind), a script-returned `error` is
   thrown as :browser/locator-invalid with the same shape Playwright throws, an
   unsupported locator kind is loud before any call, and empty boundaries take
   the plain query-all path."
  (:require [clojure.test :refer [deftest is testing]]
            [clojure.string :as str]
            [etaoin.api :as eta]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.browser.prune :as prune]
            [shiftlefter.webdriver.etaoin.browser :as eb]))

(def ^:private element-key :element-6066-11e4-a52e-4f735466cecf)

(defn- run-pruned
  "Call query-all-pruned on a stub driver with js-execute answering `answer`;
   returns {:result r-or-nil :thrown e-or-nil :calls [[script & args] …]}."
  [scope locator boundaries answer]
  (let [calls (atom [])
        browser (eb/make-etaoin-browser {:type :chrome})]
    (with-redefs [eta/js-execute (fn [_driver script & args]
                                   (swap! calls conj (into [script] args))
                                   answer)
                  eta/el->ref (fn [id] {:ref id})]
      (let [r (try {:result (bp/query-all-pruned browser scope locator boundaries)}
                   (catch Exception e {:thrown e}))]
        (assoc r :calls @calls)))))

(deftest one-js-execute-per-hop-with-json-locator-args
  (testing "candidate + boundary set ride one script call as JSON; nodes unwrap to handles"
    (let [{:keys [result calls]} (run-pruned {:el "scope-1"} {:q {:xpath ".//span"}}
                                             [{:q {:xpath ".//article"}} {:q {:testid "ad"}}]
                                             {:nodes [{element-key "e1"} {element-key "e2"}]})]
      (is (= [{:el "e1"} {:el "e2"}] result))
      (is (= 1 (count calls)) "exactly one browser round trip per hop")
      (let [[script scope cand bs] (first calls)]
        (is (= prune/etaoin-script script))
        (is (= {:ref "scope-1"} scope) "the scope element travels as a WebDriver ref")
        (is (= "{\"kind\":\"xpath\",\"value\":\".//span\"}" cand))
        (is (= "[{\"kind\":\"xpath\",\"value\":\".//article\"},{\"kind\":\"css\",\"value\":\"[data-testid='ad']\"}]" bs)
            "testid normalized to css, xpath untouched, any kind in one set")))))

(deftest document-scope-passes-nil
  (let [{:keys [calls]} (run-pruned :document {:q {:css ".post"}} [{:q {:css ".ad"}}] {:nodes []})]
    (is (= nil (second (first calls))) "document scope → null, the script falls back to document")))

(deftest a-script-error-is-the-shared-locator-diagnostic
  (testing "pin 3: caught in the script, returned as data, thrown with the Playwright shape"
    (let [{:keys [thrown]} (run-pruned :document {:q {:xpath "//a["}} [{:q {:css ".ad"}}]
                                       {:error {:kind "xpath" :value "//a[" :message "SyntaxError: not a valid XPath expression."}})
          d (ex-data thrown)]
      (is (some? thrown))
      (is (= :browser/locator-invalid (:type d)))
      (is (= :xpath (:kind d)))
      (is (= "//a[" (:value d)))
      (is (re-find #"not a valid XPath" (:message d)))
      (is (= "EtaoinBrowser/query-all-pruned" (:location d))))))

(deftest an-unsupported-locator-kind-is-loud-before-any-call
  (testing "pin 2: neither CSS-normalizable nor XPath → :browser/locator-unsupported, no round trip"
    (let [{:keys [thrown calls]} (run-pruned :document {:q {:css ".post"}} [{:q {:weird "x"}}] {:nodes []})]
      (is (= :browser/locator-unsupported (:type (ex-data thrown))) (some-> thrown ex-message))
      (is (empty? calls)))))

(deftest empty-boundaries-take-the-plain-query-path
  (let [queried (atom [])
        browser (eb/make-etaoin-browser {:type :chrome})]
    (with-redefs [eta/query-all (fn [_driver q] (swap! queried conj q) ["x1"])
                  eta/js-execute (fn [& _] (throw (ex-info "must not run the script" {})))]
      (is (= [{:el "x1"}] (bp/query-all-pruned browser :document {:q {:xpath "//h2"}} [])))
      (is (= [{:xpath "//h2"}] @queried) "XPath goes straight to the driver when there is nothing to prune"))))

(deftest the-script-text-is-the-shared-kernel
  (testing "both adapters run the same kernel; the etaoin wrapper reads arguments[0..2]"
    (is (str/starts-with? prune/etaoin-script prune/core-js))
    (is (str/includes? prune/etaoin-script "JSON.parse(arguments[1])"))
    (is (str/starts-with? prune/playwright-prune-script "(args) => {"))
    (doseq [wrapper [prune/playwright-prune-script prune/playwright-count-script
                     prune/playwright-count-script-for-document prune/playwright-engine]]
      (is (str/includes? wrapper prune/core-js) "every wrapper holds the kernel verbatim"))
    (is (str/starts-with? prune/playwright-count-script "(scope, args) => {"))
    (is (str/starts-with? prune/playwright-count-script-for-document "(args) => {"))
    (is (= "sl-prune={\"c\":{\"kind\":\"css\",\"value\":\"a >> b\"},\"b\":[]}"
           (prune/engine-selector "{\"kind\":\"css\",\"value\":\"a >> b\"}" "[]"))
        "the engine's selector text: its name, then one JSON body")
    (is (str/includes? prune/core-js "n !== scope && scope.contains(n)")
        "the `//` trap: XPath results kept only inside the scope, never the scope")
    (is (str/includes? prune/core-js "while (p && p !== scope)")
        "pin 1: the walk stops AT the scope and never tests it")))
