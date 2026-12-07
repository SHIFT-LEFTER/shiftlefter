(ns shiftlefter.webdriver.etaoin.stale-member-test
  "sl-g42r, the WebDriver half, no browser: a FOUND element (`{:el}`) whose
   node has left the page is the driver's `stale element reference` for
   every operation — `visible?` no longer swallows it into false, and
   `element-count` no longer answers 1 without asking. An ABSENT element
   keeps its answers (not visible; a count of what matches)."
  (:require [clojure.test :refer [deftest is testing]]
            [etaoin.api :as eta]
            [shiftlefter.browser.errors :as browser-errors]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.webdriver.etaoin.browser :as eb]))

(defn- driver-says [code]
  (ex-info (str "throw+: " code) {:type :etaoin/http-error
                                  :response {:value {:error code :message (str code ": details")}}}))

(deftest visible-raises-on-a-stale-found-element
  (let [browser (eb/make-etaoin-browser {:session "s"})]
    (with-redefs [eta/displayed-el? (fn [_ _] (throw (driver-says "stale element reference")))]
      (let [e (try (bp/visible? browser {:el "h"}) nil (catch Exception e e))]
        (is (browser-errors/stale-member-error? e) "not false: the node is gone, the step looks again")
        (is (= :visible? (:op (ex-data e))) "composed at the adapter boundary")))))

(deftest visible-stays-false-for-what-was-never-there
  (let [browser (eb/make-etaoin-browser {:session "s"})]
    ;; sl-b2fz: since sl-jmks a query is found with Find Elements, so the
    ;; stubs answer it; these two had fallen through to a real HTTP call
    ;; whose transport error visible? swallowed into the same false
    (testing "a query that matches nothing"
      (with-redefs [eta/query-all (fn [_ _] [])
                    eta/query (fn [_ _] (throw (driver-says "no such element")))]
        (is (false? (bp/visible? browser {:q {:css "#gone"}})))))
    (testing "a stale answer on a QUERY target is not a found element going stale"
      (with-redefs [eta/query-all (fn [_ _] ["e1"])
                    eta/displayed-el? (fn [_ _] (throw (driver-says "stale element reference")))]
        (is (false? (bp/visible? browser {:q {:css "#flux"}})))))
    (testing "any other failure on a found element is still false"
      (with-redefs [eta/displayed-el? (fn [_ _] (throw (driver-says "no such element")))]
        (is (false? (bp/visible? browser {:el "h"})))))))

(deftest count-asks-the-driver-about-a-found-element
  (let [browser (eb/make-etaoin-browser {:session "s"})]
    (testing "still in the page: 1"
      (let [asked (atom [])]
        (with-redefs [eta/get-element-tag-el (fn [_ el] (swap! asked conj el) "div")]
          (is (= 1 (bp/element-count browser {:el "h"})))
          (is (= ["h"] @asked)))))
    (testing "gone: the driver's stale answer, never a 1"
      (with-redefs [eta/get-element-tag-el (fn [_ _] (throw (driver-says "stale element reference")))]
        (let [e (try (bp/element-count browser {:el "h"}) nil (catch Exception e e))]
          (is (browser-errors/stale-member-error? e)))))
    (testing "a query target is counted as before"
      (with-redefs [eta/query-all (fn [_ _] ["a" "b"])]
        (is (= 2 (bp/element-count browser {:q {:css ".x"}})))))))

(deftest visible-raises-on-every-failure-that-is-not-absence
  ;; sl-b2fz: only absence is "not visible"
  (let [browser (eb/make-etaoin-browser {:session "s"})
        transport (ex-info "throw+: transport" {:type :etaoin/http-ex :method :post :path "session/s/elements"}
                           (java.net.ConnectException. "Connection refused"))]
    (testing "a transport throw on the find: the observation edge, not false"
      (with-redefs [eta/query-all (fn [_ _] (throw transport))]
        (let [e (try (bp/visible? browser {:q {:css "#x"}}) nil (catch Exception e e))]
          (is (browser-errors/observation-error? e) (pr-str e))
          (is (= :visible? (:op (ex-data e)))))))
    (testing "a transport throw on the read of a found element"
      (with-redefs [eta/query-all (fn [_ _] ["e1"])
                    eta/displayed-el? (fn [_ _] (throw transport))]
        (is (browser-errors/observation-error?
             (try (bp/visible? browser {:q {:css "#x"}}) nil (catch Exception e e))))))
    (testing "any other driver answer (a dead session) propagates"
      (with-redefs [eta/query-all (fn [_ _] (throw (driver-says "invalid session id")))]
        (let [e (try (bp/visible? browser {:q {:css "#x"}}) nil (catch Exception e e))]
          (is (= "invalid session id" (browser-errors/webdriver-error-code e))))))))
