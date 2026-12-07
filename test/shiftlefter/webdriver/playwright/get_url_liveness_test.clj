(ns shiftlefter.webdriver.playwright.get-url-liveness-test
  "sl-ft8d (Warden B05): Playwright `get-url` answered from a dead
   transport. It pumped with a cookie read that swallowed every throw, then
   read `Page.url()` — a field the client keeps locally — so with the
   driver process or its pipe gone the last-known address came back:
   'should be on X' passed and a page-address capture bound on a browser
   that could not be reached. Now the round trip's answer is the proof the
   browser is there: its throw is the read's, an observation failure
   (UNOBSERVED, exit 4) like every other read.

   The page and context are java.lang.reflect.Proxy instances of the REAL
   Playwright interfaces; the throw is a real PlaywrightException with the
   client's own connection-closed words. The live proof (a killed driver
   process) is sl-qozj."
  (:require [clojure.test :refer [deftest is testing]]
            [shiftlefter.browser.errors :as errors]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.webdriver.playwright.browser :as pw-browser])
  (:import [java.lang.reflect InvocationHandler Proxy]))

(defn- proxy-of [^Class iface f]
  (Proxy/newProxyInstance
   (.getClassLoader iface) (into-array Class [iface])
   (reify InvocationHandler
     (invoke [_ proxy m args]
       (case (.getName m)
         "hashCode" (int (System/identityHashCode proxy))
         "equals" (identical? proxy (first args))
         "toString" (str "stub:" (.getSimpleName iface))
         (f (.getName m) args))))))

(defn- browser-with
  "A browser over a page whose url() answers the cached `url`, in a
   context whose cookies() runs `cookies`; `calls` records the order."
  [url cookies calls]
  (let [context (proxy-of com.microsoft.playwright.BrowserContext
                          (fn [method _]
                            (swap! calls conj [:context method])
                            (case method
                              "cookies" (cookies)
                              nil)))
        page (proxy-of com.microsoft.playwright.Page
                       (fn [method _]
                         (case method
                           "isClosed" false
                           "url" (do (swap! calls conj [:page "url"]) url)
                           "context" context
                           nil)))]
    (pw-browser/make-playwright-browser
     page {:playwright nil :browser nil :context context
           :last-dialog (atom nil) :active-frame (atom nil)})))

(deftest a-dead-transport-is-an-observation-failure-not-the-last-address
  (let [calls (atom [])
        b (browser-with "http://h/cached"
                        #(throw (com.microsoft.playwright.PlaywrightException.
                                 "Playwright connection closed"))
                        calls)
        thrown (try (bp/get-url b) nil (catch Exception e e))]
    (is (some? thrown) "the cached address never comes back")
    (is (not-any? #{[:page "url"]} @calls) "the local field is not read once the round trip failed")
    (is (errors/observation-error? thrown) (pr-str (ex-data thrown)))
    (testing "the step layer's classifier labels it :observation (UNOBSERVED, exit 4)"
      (let [e (try (errors/classify-observation #(bp/get-url b)) nil
                   (catch clojure.lang.ExceptionInfo e e))]
        (is (= :observation (:error/class (ex-data e))))
        (is (re-find #"Driver unreachable: get-url — the Playwright connection closed"
                     (ex-message e))
            (ex-message e))))))

(deftest a-live-browser-answers-its-address-after-the-round-trip
  ;; sl-rl57 unchanged: the round trip comes FIRST, so an address the page
  ;; moved itself (pushState) is delivered before the local read.
  (let [calls (atom [])
        b (browser-with "http://h/now" (constantly []) calls)]
    (is (= "http://h/now" (bp/get-url b)))
    (is (= [[:context "cookies"] [:page "url"]] @calls))))
