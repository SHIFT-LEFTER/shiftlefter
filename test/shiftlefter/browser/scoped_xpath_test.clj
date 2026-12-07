(ns shiftlefter.browser.scoped-xpath-test
  "sl-gojo (Warden 0.5.8), without a browser: inside an element scope an
   XPath keeps only elements inside that scope, on both backends, whatever
   its form. Each adapter routes a scoped XPath through the prune kernel
   with NO boundaries — the in-scope filter — instead of the driver's own
   scoped search (W3C Find Elements From Element answers `//x` from the
   whole document; Playwright's engine prefixes `.` to a leading `/` only).
   A scoped CSS locator and a document-scope XPath keep their native path.
   The live parity pair is demo/fixture/scoped_xpath_e2e_test."
  (:require [cheshire.core :as json]
            [clojure.test :refer [deftest is testing]]
            [etaoin.api :as eta]
            [shiftlefter.browser.prune :as prune]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.webdriver.etaoin.browser :as eb]
            [shiftlefter.webdriver.playwright.browser :as pwb]))

(def ^:private xp {:q {:xpath "(//span[@class='author'])[1]"}})
(def ^:private css {:q {:css "span.author"}})
(def ^:private el-key :element-6066-11e4-a52e-4f735466cecf)

;; -----------------------------------------------------------------------------
;; WebDriver
;; -----------------------------------------------------------------------------

(defn- etaoin [] (eb/->EtaoinBrowser {:session "s"} (atom [])))

(defn- etaoin-calls [locator scope script-result]
  (let [calls (atom [])]
    (with-redefs [eta/js-execute (fn [_ script & args] (swap! calls conj [:js script (vec args)]) script-result)
                  eta/query-all-from (fn [_ el q] (swap! calls conj [:query-all-from el q]) ["c1"])
                  eta/query-all (fn [_ q] (swap! calls conj [:query-all q]) ["d1"])]
      [(try (bp/query-all (etaoin) scope locator) (catch clojure.lang.ExceptionInfo e e)) @calls])))

(deftest webdriver-scoped-xpath-goes-through-the-in-scope-filter
  (let [[r calls] (etaoin-calls xp {:el "scope-id"} {:nodes [{el-key "n1"}]})
        [[kind script [scope-ref cand bs]]] calls]
    (is (= [{:el "n1"}] r))
    (is (= 1 (count calls)) "one round trip")
    (is (= [:js prune/etaoin-script] [kind script]))
    (is (= "scope-id" (get scope-ref el-key)) "the scope element is the script's scope")
    (is (= {"kind" "xpath" "value" "(//span[@class='author'])[1]"} (json/parse-string cand)))
    (is (= "[]" bs) "no boundaries: the filter alone")))

(deftest webdriver-scoped-css-and-document-xpath-keep-their-native-path
  (is (= [[:query-all-from "scope-id" {:css "span.author"}]] (second (etaoin-calls css {:el "scope-id"} nil))))
  (is (= [[:query-all {:xpath "(//span[@class='author'])[1]"}]] (second (etaoin-calls xp :document nil)))))

(deftest webdriver-a-malformed-scoped-xpath-is-locator-invalid
  (let [[r _] (etaoin-calls xp {:el "scope-id"} {:error {:kind "xpath" :value "((" :message "bad"}})]
    (is (= :browser/locator-invalid (:type (ex-data r))) (pr-str (ex-data r)))))

;; -----------------------------------------------------------------------------
;; Playwright
;; -----------------------------------------------------------------------------

(defn- playwright [members]
  (pwb/make-playwright-browser
   (reify com.microsoft.playwright.Page (isClosed [_] false))
   (cond-> {:playwright nil :browser nil :context nil
            :last-dialog (atom nil) :active-frame (atom nil) :members members}
     (= :current members) (assoc :prune-engine? true))))

(deftest playwright-scoped-xpath-goes-through-the-in-scope-filter-in-either-mode
  (doseq [members [:found :current]]
    (testing (name members)
      (let [calls (atom [])
            scope-loc (reify com.microsoft.playwright.Locator)]
        (with-redefs [pwb/found-prune! (fn [_page scope-handle cand bs]
                                         (swap! calls conj [:found scope-handle cand bs]) [{:el :n1}])
                      pwb/current-prune (fn [_page _ctx scope cand bs]
                                          (swap! calls conj [:current (:el scope) cand bs]) [{:el :n1}])
                      pwb/scope->element-handle (fn [scope] (:el scope))]
          (is (= [{:el :n1}] (bp/query-all (playwright members) {:el scope-loc} xp))))
        (let [[[mode scope cand bs]] @calls]
          (is (= 1 (count @calls)))
          (is (= members mode))
          (is (identical? scope-loc scope))
          (is (= "xpath" (get (json/parse-string cand) "kind")))
          (is (= "[]" bs)))))))
