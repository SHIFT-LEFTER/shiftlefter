(ns shiftlefter.webdriver.boundary-test
  "Tower P2 for sl-u5gg: 'nothing driver-shaped leaves an adapter' as a fact
   the suite checks, not a count of edit sites. Walks `(:sigs bp/IBrowser)`
   and invokes EVERY protocol method on each adapter record over a driver
   that throws the driver library's own exception on any call — etaoin's
   slingshot `throw+` map (the sl-6qf6 fixture) through the one HTTP seam
   `etaoin.api/execute`; a PlaywrightException from a `Page` proxy — and
   asserts that whatever comes out is either a value (an op that swallows
   by design, e.g. `visible?`'s false-on-absence, or the identity reader's
   unverified outcome) or a COMPOSED ex-info: `:boundary true`, `:raw`
   carrying the dump, and no `:driver` / `:stacktrace` at the top level.
   A method a future edit forgets to wrap fails here by name."
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [etaoin.api :as eta]
            [shiftlefter.browser.errors :as errors]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.webdriver.etaoin.browser :as eta-browser]
            [shiftlefter.webdriver.playwright.browser :as pw-browser]))

(def ^:private dump
  (edn/read-string (slurp "test/fixtures/browser/refused-navigation-ex-data.edn")))

(def ^:private dummy-args
  "One plausible value per protocol parameter name."
  {'url "http://127.0.0.1:1/"
   'locator {:q {:css "#x"}}
   'from-locator {:q {:css "#a"}}
   'to-locator {:q {:css "#b"}}
   'text "t"
   'position :top
   'key-str "Enter"
   'attribute "id"
   'width 100
   'height 100
   'scope nil
   'boundaries [{:q {:css "section"}}]
   'target {:q {:css "#x"}}
   ;; sl-zpau: the window operations
   'opts {:details? false}
   'handle "no-such-window-handle"
   'rule {:contains "/panel"}
   'declared {:role "button" :name "x"}})

(defn- args-for [arglist]
  (mapv (fn [p] (get dummy-args (symbol (str/replace (name p) #"^_" "")) ::missing))
        (rest arglist)))

(defn- composed-or-value?
  "Invoke `f`; true when it returned a value or threw a composed boundary
   error; a map describing the leak otherwise."
  [f]
  (try
    (f)
    true
    (catch clojure.lang.ExceptionInfo e
      (let [d (ex-data e)]
        (if (or (and (errors/boundary-error? e)
                     (contains? d :raw)
                     (not (contains? d :driver))
                     (not (contains? (get-in d [:response :value]) :stacktrace)))
                ;; sl-9cjbd: the WebDriver record refuses a switch by
                ;; address before any driver call — our own words, with
                ;; no driver answer to carry
                (= :browser/window-by-address-unsupported (:type d)))
          true
          {:leak :unboundaried-ex-info :type (:type d) :message (subs (str (ex-message e)) 0 (min 120 (count (str (ex-message e)))))})))
    (catch Throwable t
      {:leak (.getName (class t)) :message (subs (str (ex-message t)) 0 (min 120 (count (str (ex-message t)))))})))

(defn- walk-protocol
  "For every IBrowser method, every arglist: invoke on `browser`, collect leaks."
  [browser]
  (into {}
        (for [[m {:keys [arglists]}] (:sigs bp/IBrowser)
              arglist arglists
              :let [f (ns-resolve 'shiftlefter.browser.protocol (symbol (name m)))
                    args (args-for arglist)
                    r (if (some #{::missing} args)
                        {:leak :no-dummy-arg :arglist arglist}
                        (composed-or-value? (fn [] (apply f browser args))))]
              :when (not (true? r))]
          [(symbol (name m)) r])))

(deftest every-etaoin-method-is-behind-the-boundary
  ;; Every etaoin.api op reaches the driver through `execute`; make it throw
  ;; the real dump (sl-6qf6 fixture) the way slingshot does.
  (with-redefs [eta/execute (fn [& _] (throw (ex-info (str "throw+: " (pr-str dump)) dump)))]
    (let [browser (eta-browser/->EtaoinBrowser {:session "s" :host "127.0.0.1" :port 9515
                                                :type :chrome :capabilities {}}
                                               (atom []))
          leaks (walk-protocol browser)]
      (is (= {} leaks) (str "methods that let a driver-shaped exception out: " (pr-str leaks)))
      (testing "and the composed error from a sample op is the whole contract"
        (let [e (try (bp/click! browser {:q {:css "#x"}}) nil
                     (catch clojure.lang.ExceptionInfo e e))]
          (is (= dump (:raw (ex-data e))))
          (is (= :click! (:op (ex-data e))))
          (is (str/starts-with? (ex-message e) "click! {:q {:css \"#x\"}} — ")))))))

(deftest every-playwright-method-is-behind-the-boundary
  (let [page-cls (try (Class/forName "com.microsoft.playwright.Page") (catch Throwable _ nil))
        ex-cls (try (Class/forName "com.microsoft.playwright.PlaywrightException") (catch Throwable _ nil))]
    (if-not (and page-cls ex-cls)
      (is true "pending: Playwright not on this classpath")
      (let [throw! (fn [] (throw (.newInstance (.getConstructor ^Class ex-cls (into-array Class [String]))
                                               (object-array ["Timeout 30000ms exceeded.\n=== logs ===\nwaiting for locator('#x')"]))))
            ;; A Page whose every method throws the driver's exception; the
            ;; locator chain (page.locator → Locator.click) never gets past
            ;; the first call.
            page (java.lang.reflect.Proxy/newProxyInstance
                  (.getClassLoader ^Class page-cls)
                  (into-array Class [page-cls])
                  (reify java.lang.reflect.InvocationHandler
                    (invoke [_ _ m _]
                      (case (.getName ^java.lang.reflect.Method m)
                        "toString" "fake-page"
                        "hashCode" (int 1)
                        "equals" false
                        (throw!)))))
            ;; the record's context atoms, as launch-playwright-browser builds them
            browser (pw-browser/->PlaywrightBrowser page {:last-dialog (atom nil) :active-frame (atom nil)
                                                          :current-page (atom page)})
            leaks (walk-protocol browser)]
        (is (= {} leaks) (str "methods that let a PlaywrightException out: " (pr-str leaks)))
        (let [e (try (bp/click! browser {:q {:css "#x"}}) nil
                     (catch clojure.lang.ExceptionInfo e e))]
          (is (= :playwright/error (:type (ex-data e))))
          (is (= "com.microsoft.playwright.PlaywrightException" (get-in (ex-data e) [:raw :class])))
          (is (= "click! {:q {:css \"#x\"}} — PlaywrightException: Timeout 30000ms exceeded." (ex-message e))))))))
