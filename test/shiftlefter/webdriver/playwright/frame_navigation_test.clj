(ns shiftlefter.webdriver.playwright.frame-navigation-test
  "sl-eo0v (a), the Chair 11-24 23:05: after `switches to frame X`, a
   TOP-LEVEL navigation returns Playwright to the main page, as WebDriver
   does. The scope is resolved by `current-scope`: a frame that is detached
   AFTER the page's main frame navigated is left, and the page answers; a
   frame removed by script with no top-level navigation is still
   `:browser/frame-detached` (WebDriver's no such frame); a navigation
   inside the frame, or a same-document one on the page, keeps the frame.
   Proxies of the real Playwright interfaces stand in for the browser; the
   live pair is sl-qozj's to run."
  (:require [clojure.test :refer [deftest is testing]]
            [shiftlefter.webdriver.playwright.browser :as b])
  (:import [java.lang.reflect InvocationHandler Proxy]
           [com.microsoft.playwright BrowserContext Frame Page]))

(defn- proxy-of
  "A Proxy of `iface` answering by method name from `answers` (a fn of the
   args, or a value); identity for equals/hashCode; nil otherwise."
  [^Class iface answers]
  (Proxy/newProxyInstance
   (.getClassLoader iface) (into-array Class [iface])
   (reify InvocationHandler
     (invoke [_ proxy m args]
       (let [n (.getName m)]
         (case n
           "hashCode" (int (System/identityHashCode proxy))
           "equals" (identical? proxy (first args))
           "toString" (str "double:" (.getSimpleName iface))
           (let [a (get answers n)]
             (if (fn? a) (a (vec args)) a))))))))

(defn- world
  "A page with a main frame and one iframe. `:navigate-main!` and
   `:navigate-child!` fire the page's framenavigated listeners as Playwright
   would; `:detach!` takes the iframe off the page."
  []
  (let [listeners (atom [])
        detached (atom false)
        main (proxy-of Frame {"isDetached" false})
        child (proxy-of Frame {"isDetached" (fn [_] @detached)})
        ctx (proxy-of BrowserContext {"cookies" (fn [_] (java.util.ArrayList.))})
        page (proxy-of Page {"isClosed" false
                             "mainFrame" main
                             "context" ctx
                             "onFrameNavigated" (fn [[c]] (swap! listeners conj c) nil)})
        fire! (fn [f] (doseq [^java.util.function.Consumer c @listeners] (.accept c f)))]
    {:page page :child child :listeners listeners
     :navigate-main! #(fire! main)
     :navigate-child! #(fire! child)
     :detach! #(reset! detached true)}))

(defn- switched-into
  "A pw-context on `page`, switched into `child` the way `switch-to-frame!`
   leaves it."
  [{:keys [page child]}]
  (let [ctx (#'b/complete-context page {})]
    (#'b/enter-frame! ctx page child)
    ctx))

(defn- scope [ctx] (#'b/current-scope ctx))

(deftest a-frame-is-the-scope-until-something-moves
  (let [{:keys [child] :as w} (world)
        ctx (switched-into w)]
    (is (identical? child (scope ctx)))))

(deftest a-top-level-navigation-returns-to-the-main-page
  (let [{:keys [page] :as w} (world)
        ctx (switched-into w)]
    ;; the payment iframe's submit navigates the whole page: the main frame
    ;; navigates and the old iframe leaves with the old document
    ((:navigate-main! w))
    ((:detach! w))
    (is (identical? page (scope ctx)) "the page answers, as WebDriver's top-level context does")
    (is (nil? @(:active-frame ctx)) "the frame is left, not merely skipped")
    (is (identical? page (scope ctx)) "and stays left")))

(deftest a-frame-removed-by-script-is-still-detached
  (let [w (world)
        ctx (switched-into w)]
    ((:detach! w))
    (let [e (try (scope ctx) nil (catch clojure.lang.ExceptionInfo e e))]
      (is (= :browser/frame-detached (:type (ex-data e)))
          "no top-level navigation: WebDriver answers no such frame; so does this"))))

(deftest a-navigation-that-keeps-the-frame-keeps-the-scope
  (testing "inside the iframe (WebDriver stays in the frame)"
    (let [{:keys [child] :as w} (world)
          ctx (switched-into w)]
      ((:navigate-child! w))
      (is (identical? child (scope ctx)))))
  (testing "a same-document navigation on the page (pushState): the iframe is still there"
    (let [{:keys [child] :as w} (world)
          ctx (switched-into w)]
      ((:navigate-main! w))
      (is (identical? child (scope ctx))))))

(deftest a-switch-made-before-the-navigation-is-what-counts
  (let [{:keys [page child] :as w} (world)
        ctx (#'b/complete-context page {})]
    ((:navigate-main! w))
    (#'b/enter-frame! ctx page child)
    ((:detach! w))
    (is (= :browser/frame-detached
           (:type (ex-data (try (scope ctx) nil (catch clojure.lang.ExceptionInfo e e)))))
        "a navigation before the switch says nothing about this frame")))

(deftest the-listener-is-registered-once-per-page
  (let [{:keys [page child listeners] :as w} (world)
        ctx (switched-into w)]
    (#'b/enter-frame! ctx page child)
    (#'b/enter-frame! ctx page child)
    (is (= 1 (count @listeners)))
    (is (some? w))))

(deftest leaving-the-frame-forgets-the-switch
  (let [{:keys [page] :as w} (world)
        ctx (switched-into w)]
    (#'b/leave-frame! ctx)
    (is (nil? @(:active-frame ctx)))
    (is (nil? @(:frame-switch ctx)))
    (is (identical? page (scope ctx)))))
