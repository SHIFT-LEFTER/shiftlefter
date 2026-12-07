(ns shiftlefter.webdriver.playwright.attach-as-it-is-test
  "sl-h1qit, without a browser: an attach over `:cdp-endpoint` takes
   Playwright's media emulation off every page — the ones open at the
   connect and each one the app opens later — so a dark app stays dark
   while a run is attached. A costume attach does not. `Playwright.create()`
   is the `create-playwright` seam, stubbed with reified Playwright
   objects that record the `emulateMedia` calls. The live measurement is
   in cdp_attach_live_e2e_test."
  (:require [clojure.test :refer [deftest is testing]]
            [shiftlefter.webdriver.playwright.browser :as pwb])
  (:import [com.microsoft.playwright Browser BrowserContext BrowserType Page Page$EmulateMediaOptions Playwright]))

(defn- page [calls]
  (reify Page
    (isClosed [_] false)
    (^void emulateMedia [this ^Page$EmulateMediaOptions o] (swap! calls conj [this o]) nil)))

(defn- fake-playwright
  "A Playwright whose chromium connects to a browser with one default
   context holding `pages`; `on-page` receives the context's page listener."
  [pages on-page]
  (let [context (reify BrowserContext
                  (pages [_] (java.util.ArrayList. ^java.util.Collection pages))
                  (^void onPage [_ ^java.util.function.Consumer c] (reset! on-page c) nil)
                  (^void onConsoleMessage [_ ^java.util.function.Consumer _c] nil)
                  (^void onWebError [_ ^java.util.function.Consumer _c] nil)
                  (^void onDialog [_ ^java.util.function.Consumer _c] nil))
        browser (reify Browser
                  (contexts [_] (java.util.ArrayList. [context])))
        chromium (reify BrowserType
                   (^Browser connectOverCDP [_ ^String _endpoint] browser))]
    (reify Playwright
      (chromium [_] chromium)
      (close [_] nil))))

(defn- connect [opts pages on-page]
  (with-redefs [pwb/ensure-browsers! (fn [] nil)
                pwb/create-playwright (fn [] (fake-playwright pages on-page))]
    (pwb/connect-playwright-over-cdp (merge {:endpoint "http://127.0.0.1:1" :members :found} opts))))

(defn- all-four-off?
  "Each of the four is present-but-empty (sent as \"no-override\"); the
   media type is not sent at all."
  [^Page$EmulateMediaOptions o]
  (and (every? #(and (some? %) (not (.isPresent ^java.util.Optional %)))
               [(.colorScheme o) (.reducedMotion o) (.forcedColors o) (.contrast o)])
       (nil? (.media o))))

(deftest an-attach-to-an-endpoint-takes-the-emulation-off-every-page
  (let [calls (atom []) on-page (atom nil)
        a (page calls) b (page calls)]
    (connect {:as-it-is? true} [a b] on-page)
    (testing "every page open at the connect"
      (is (= [a b] (mapv first @calls)))
      (is (every? all-four-off? (map second @calls))))
    (testing "and each page the app opens later"
      (let [c (page calls)]
        (.accept ^java.util.function.Consumer @on-page c)
        (is (= [a b c] (mapv first @calls)))
        (is (all-four-off? (second (last @calls))))))))

(deftest a-costume-attach-keeps-playwrights-default
  (let [calls (atom []) on-page (atom nil)]
    (connect {} [(page calls)] on-page)
    (is (empty? @calls))
    (is (nil? @on-page) "no page listener for it either")))

(deftest a-page-that-will-not-take-the-call-does-not-fail-the-connect
  (let [on-page (atom nil)
        closing (reify Page
                  (isClosed [_] false)
                  (^void emulateMedia [_ ^Page$EmulateMediaOptions _o]
                    (throw (ex-info "Target page, context or browser has been closed" {}))))]
    (is (some? (connect {:as-it-is? true} [closing] on-page)))))
