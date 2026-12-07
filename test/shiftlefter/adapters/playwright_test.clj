(ns shiftlefter.adapters.playwright-test
  (:require [clojure.test :refer [deftest is testing use-fixtures]]
            [shiftlefter.adapters.playwright :as playwright]
            [shiftlefter.adapters.registry :as registry]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.demo.fixture.login]
            [shiftlefter.demo.fixture.server :as fixture-server]
            [shiftlefter.webdriver.playwright.browser :as pw-browser]))

;; =============================================================================
;; Shared
;; =============================================================================

(def ^:private live-playwright?
  (= "1" (System/getenv "SHIFTLEFTER_LIVE_PLAYWRIGHT")))

;; ZERO EXTERNAL NETWORK (sl-1dx8, same ruling as sl-xwyp): the live adapter
;; tests open the BUNDLED fixture server's /login page
;; (<title>Login</title>, <h1>Login</h1>) on 127.0.0.1 at an OS-assigned
;; port, never a third party. They used to open example.com and pin its
;; <title>; that site already dropped its <h1> once (sl-8mfn), and the
;; live-network pin (shiftlefter.live-network-pin-test) now fails the suite
;; if a live-gated test fetches a non-loopback host again.
(def ^:private fixture-base-url (atom nil))

(defn- fixture-url
  "Absolute URL of a fixture page: (fixture-url \"/login\")."
  [path]
  (str @fixture-base-url path))

(defn- fixture-server-fixture [f]
  (if live-playwright?
    (let [{:keys [server port]} (fixture-server/start-server
                                 (fixture-server/build-handler {:pages [:login]}))]
      (try
        (reset! fixture-base-url (str "http://127.0.0.1:" port))
        (f)
        (finally
          (fixture-server/stop-server server)
          (reset! fixture-base-url nil))))
    (f)))

(use-fixtures :once fixture-server-fixture)

;; =============================================================================
;; Unit Tests (no live browser required)
;; =============================================================================

(deftest test-playwright-adapter-in-registry
  (testing "Playwright adapter is registered"
    (let [adapter (registry/get-adapter :playwright)]
      (is (map? adapter))
      (is (fn? (:factory adapter)))
      (is (fn? (:cleanup adapter))))))

(deftest test-create-browser-error-handling
  (if live-playwright?
    (testing "create-browser returns structured error on failure"
      ;; Test with an invalid browser-type to trigger a runtime error.
      ;; The adapter should never throw — always return {:error ...}.
      (let [result (playwright/create-browser
                    {:headless true :adapter-opts {:browser-type :invalid}})]
        (is (:error result) "Invalid browser-type should return error, not throw")
        (is (= :adapter/create-failed (-> result :error :type)))))
    (testing "skipped - no SHIFTLEFTER_LIVE_PLAYWRIGHT=1"
      (is true))))

(deftest test-invalid-members-value-is-a-structured-error
  (testing "an unknown :members value errors before any browser launches (sl-tnx)"
    (let [result (playwright/create-browser {:headless true :members :turbo})]
      (is (= :adapter/create-failed (-> result :error :type)))
      (is (re-find #":members" (-> result :error :message))
          "the error names the offending key")
      (is (re-find #":current \(default\) or :found" (-> result :error :message))
          "the error teaches the valid values"))))

(deftest the-members-mode-is-checked-on-both-entry-points
  ;; sl-74hq (Astra's ask): the costume attach path checks :members as
  ;; create does, and an :adapter-opts :members never overrides it.
  (require 'shiftlefter.webdriver.playwright.browser)
  (let [launched (atom 0) connected (atom 0)]
    (with-redefs-fn {(resolve 'shiftlefter.webdriver.playwright.browser/launch-playwright-browser)
                     (fn [_] (swap! launched inc) (throw (ex-info "must not launch" {})))
                     (resolve 'shiftlefter.webdriver.playwright.browser/connect-playwright-over-cdp)
                     (fn [_] (swap! connected inc) (throw (ex-info "must not connect" {})))}
      (fn []
        (testing "attach refuses the retired :fast before connecting"
          (let [r (playwright/attach-costume {:members :fast} 51234)]
            (is (:error r))
            (is (re-find #":fast" (str (-> r :error :message))))
            (is (zero? @connected) "the attach factory was never called")))
        (testing "an :adapter-opts :members is refused on create, never merged over :config"
          (let [r (playwright/create-browser {:headless true :members :current :adapter-opts {:members :fast}})]
            (is (= :adapter/create-failed (-> r :error :type)))
            (is (re-find #"goes under the interface's :config" (str (-> r :error :message))))
            (is (zero? @launched))))
        (testing "and on attach"
          (let [r (playwright/attach-costume {:adapter-opts {:members :found}} 51234)]
            (is (:error r))
            (is (zero? @connected))))))))

;; -----------------------------------------------------------------------------
;; :cdp-endpoint — connect instead of launch (sl-xh38). No browser starts:
;; both entry points of the browser namespace are stubbed.
;; -----------------------------------------------------------------------------

(defn- with-stubbed-browser-ns
  "Run `f` with launch and connect stubbed; returns {:launched [opts…]
   :connected [opts…] :result (f)}. `connect` is what the connect stub
   does with its opts (default: return a marker browser)."
  ([f] (with-stubbed-browser-ns (fn [_] ::attached) f))
  ([connect f]
   (require 'shiftlefter.webdriver.playwright.browser)
   (let [launched (atom []) connected (atom [])]
     (with-redefs-fn {(resolve 'shiftlefter.webdriver.playwright.browser/launch-playwright-browser)
                      (fn [opts] (swap! launched conj opts) ::launched)
                      (resolve 'shiftlefter.webdriver.playwright.browser/connect-playwright-over-cdp)
                      (fn [opts] (swap! connected conj opts) (connect opts))}
       (fn [] (let [r (f)] {:launched @launched :connected @connected :result r}))))))

(deftest a-cdp-endpoint-connects-instead-of-launching
  (testing "with the key: one connect, to that endpoint, and no launch"
    (let [{:keys [launched connected result]}
          (with-stubbed-browser-ns
            #(playwright/create-browser {:cdp-endpoint "http://127.0.0.1:9333" :members :found}))]
      (is (= {:ok {:browser ::attached}} result))
      (is (= [{:endpoint "http://127.0.0.1:9333" :members :found
               ;; sl-9cjbd: an app's windows are not ours to guess among
               :choose-window? true
               ;; sl-h1qit: and its colors are not ours to change
               :as-it-is? true}]
             connected))
      (is (empty? launched))))
  (testing ":members defaults as on a launch"
    (let [{:keys [connected]} (with-stubbed-browser-ns
                                #(playwright/create-browser {:cdp-endpoint "ws://127.0.0.1:9333/devtools/browser/abc"}))]
      (is (= [{:endpoint "ws://127.0.0.1:9333/devtools/browser/abc" :members pw-browser/default-members
               :choose-window? true
               ;; sl-h1qit: and its colors are not ours to change
               :as-it-is? true}]
             connected))))
  (testing "without the key: a launch, and no connect"
    (let [{:keys [launched connected result]}
          (with-stubbed-browser-ns #(playwright/create-browser {:headless true}))]
      (is (= {:ok {:browser ::launched}} result))
      (is (= 1 (count launched)))
      (is (empty? connected)))))

(deftest a-cdp-endpoint-beside-a-launch-setting-never-connects
  (doseq [[cfg said] [[{:headless false} ":headless means nothing next to :cdp-endpoint"]
                      [{:adapter-opts {:channel "chrome"}} ":adapter-opts :channel means nothing"]
                      [{:adapter-opts {:browser-type :firefox}} ":adapter-opts :browser-type means nothing"]
                      [{:adapter-opts {:headless true}} ":adapter-opts :headless means nothing"]
                      [{:headless true :adapter-opts {:channel "chrome"}}
                       ":headless, :adapter-opts :channel mean nothing next to :cdp-endpoint"]]]
    (testing (pr-str cfg)
      (let [{:keys [launched connected result]}
            (with-stubbed-browser-ns
              #(playwright/create-browser (assoc cfg :cdp-endpoint "http://127.0.0.1:9333")))]
        (is (= :adapter/create-failed (-> result :error :type)))
        (is (re-find (re-pattern (java.util.regex.Pattern/quote said)) (-> result :error :message))
            (-> result :error :message))
        (is (empty? connected) "refused before any connection")
        (is (empty? launched)))))
  (testing "an endpoint that is not a string, and a :members value nobody knows"
    (doseq [[cfg said] [[{:cdp-endpoint 9333} #":cdp-endpoint must be a string"]
                        [{:cdp-endpoint "http://127.0.0.1:9333" :members :fast} #":fast"]]]
      (let [{:keys [connected result]} (with-stubbed-browser-ns #(playwright/create-browser cfg))]
        (is (= :adapter/create-failed (-> result :error :type)))
        (is (re-find said (-> result :error :message)))
        (is (empty? connected))))))

(deftest a-failed-attach-says-which-endpoint-and-what-to-check
  ;; Playwright's own words for a port nobody listens on, first line of several.
  (let [{:keys [result]}
        (with-stubbed-browser-ns
          (fn [_] (throw (ex-info (str "Error {\n  message='connect ECONNREFUSED 127.0.0.1:9333\n"
                                       "Call log:\n  - <ws preparing> retrieving websocket url from http://127.0.0.1:9333")
                                  {})))
          #(playwright/create-browser {:cdp-endpoint "http://127.0.0.1:9333"}))
        msg (-> result :error :message)]
    (is (= :adapter/create-failed (-> result :error :type)))
    (is (re-find #"^Playwright could not attach to http://127\.0\.0\.1:9333: " msg))
    (is (re-find #"is the app running with --remote-debugging-port\?$" msg))
    (is (not (re-find #"\n" msg)) "one line: the call log stays out of it")))

(deftest test-close-browser-rejects-a-browserless-capability
  (testing "wrong shape (e.g. the wrapped {:ok {...}} map) is an error, not silent green (sl-9vag)"
    (doseq [bad-shape [{:ok {:browser :fake}} {} nil]]
      (let [result (playwright/close-browser bad-shape)]
        (is (= :adapter/cleanup-failed (-> result :error :type))
            (str "shape: " (pr-str bad-shape)))))))

;; =============================================================================
;; Capture (sl-sehc) — unit: the FULL chain (adapter capture fn → dynamic
;; require/resolve → browser impl fn → Page call) with a reified Page, no
;; live browser (the browser_test.clj reify pattern; Playwright's Java API
;; is interfaces, so the surface reifies).
;; =============================================================================

(defn- fake-capture-page
  "A Page answering only the two capture calls. The impl calls the no-arg
   Page.screenshot() default method, which delegates to this 1-arg override."
  [shot-bytes content-str]
  (reify com.microsoft.playwright.Page
    (^boolean isClosed [_] false)
    (^bytes screenshot [_ ^com.microsoft.playwright.Page$ScreenshotOptions _opts]
      shot-bytes)
    (^String content [_] content-str)))

(defn- capture-req
  "A capture request as the engine builds it: the handle is the capability
   map, {:browser PlaywrightBrowser}."
  [page]
  {:handle {:browser (pw-browser/make-playwright-browser
                      page {:playwright nil :browser nil :context nil
                            :last-dialog (atom nil) :active-frame (atom nil)})}})

(deftest test-capture-screenshot-through-resolve-chain
  (testing "bytes come back verbatim with the PNG envelope keys"
    (let [data (byte-array [(unchecked-byte 0x89) 0x50 0x4E 0x47 1 2 3])
          result (playwright/capture-screenshot
                  (capture-req (fake-capture-page data "<html/>")))]
      (is (identical? data (:data result)))
      (is (= "image/png" (:media-type result)))
      (is (= "png" (:ext result))))))

(deftest test-capture-page-source-through-resolve-chain
  (testing "the page's HTML comes back with the text/html envelope keys"
    (let [result (playwright/capture-page-source
                  (capture-req (fake-capture-page (byte-array 0)
                                                  "<html><p>sehc</p></html>")))]
      (is (= "<html><p>sehc</p></html>" (:data result)))
      (is (= "text/html" (:media-type result)))
      (is (= "html" (:ext result))))))

(deftest test-capture-empty-screenshot-throws
  (testing "empty bytes are a capture failure (D4 converts), never a silent ref"
    (let [e (try (playwright/capture-screenshot
                  (capture-req (fake-capture-page (byte-array 0) "")))
                 nil
                 (catch clojure.lang.ExceptionInfo e e))]
      (is (= :capture/empty-screenshot (:type (ex-data e)))))))

(deftest test-capture-requires-browser-in-handle
  (testing "a handle without :browser is a capture infrastructure failure"
    (doseq [f [playwright/capture-screenshot playwright/capture-page-source]]
      (let [e (try (f {:handle {}})
                   nil
                   (catch clojure.lang.ExceptionInfo e e))]
        (is (= :capture/no-browser (:type (ex-data e))))))))

;; =============================================================================
;; Integration Tests (require live Playwright browser)
;; =============================================================================

(deftest test-playwright-adapter-create-close
  (if live-playwright?
    (testing "create-browser and close-browser via adapter"
      (let [result (playwright/create-browser {:headless true})]
        (is (:ok result) "create-browser should succeed")
        (let [{:keys [browser]} (:ok result)]
          (is (some? browser))
          (is (satisfies? bp/IBrowser browser))
          ;; Quick smoke test against the bundled fixture server
          (bp/open-to! browser (fixture-url "/login"))
          (is (= "Login" (bp/get-title browser)))
          ;; Clean up
          (let [close-result (playwright/close-browser {:browser browser})]
            (is (= {:ok :closed} close-result))))))
    (testing "skipped - no SHIFTLEFTER_LIVE_PLAYWRIGHT=1"
      (is true))))

(deftest test-playwright-adapter-opts-passthrough
  (if live-playwright?
    (testing "adapter-opts are passed through to Playwright"
      ;; Test with :browser-type option
      (let [result (playwright/create-browser
                    {:headless true
                     :adapter-opts {:browser-type :chromium}})]
        (is (:ok result) "create-browser with adapter-opts should succeed")
        (when (:ok result)
          (let [{:keys [browser]} (:ok result)]
            (bp/open-to! browser (fixture-url "/login"))
            (is (= "Login" (bp/get-title browser)))
            (playwright/close-browser {:browser browser})))))
    (testing "skipped - no SHIFTLEFTER_LIVE_PLAYWRIGHT=1"
      (is true))))

(deftest test-playwright-via-registry
  (if live-playwright?
    (testing "create-capability :playwright works via registry"
      (let [result (registry/create-capability :playwright {:headless true})]
        (is (:ok result) "create-capability should succeed")
        (when (:ok result)
          (let [{:keys [browser]} (:ok result)]
            (is (satisfies? bp/IBrowser browser))
            (registry/cleanup-capability :playwright {:browser browser})))))
    (testing "skipped - no SHIFTLEFTER_LIVE_PLAYWRIGHT=1"
      (is true))))

(deftest test-playwright-capture-live
  (if live-playwright?
    (testing "live screenshot + page-source via the registry capture specs (sl-sehc)"
      (let [result (playwright/create-browser {:headless true})]
        (is (:ok result) "create-browser should succeed")
        (let [{:keys [browser]} (:ok result)]
          (try
            (bp/open-to! browser (str "data:text/html,<html><head><title>cap"
                                      "</title></head><body><p>sehc-live-marker"
                                      "</p></body></html>"))
            (let [handle {:browser browser}
                  shot ((:fn (registry/capture-spec :playwright :screenshot
                                                    registry/default-registry))
                        {:handle handle})
                  src ((:fn (registry/capture-spec :playwright :page-source
                                                   registry/default-registry))
                       {:handle handle})]
              (is (= "image/png" (:media-type shot)))
              (is (= "png" (:ext shot)))
              (let [^bytes data (:data shot)]
                (is (> (alength data) 100) "a real PNG, not a stub")
                (is (= [(unchecked-byte 0x89) (byte 0x50) (byte 0x4E) (byte 0x47)]
                       (vec (take 4 data)))
                    "PNG magic bytes"))
              (is (= "text/html" (:media-type src)))
              (is (= "html" (:ext src)))
              (is (re-find #"sehc-live-marker" (:data src))))
            (finally
              (playwright/close-browser {:browser browser}))))))
    (testing "skipped - no SHIFTLEFTER_LIVE_PLAYWRIGHT=1"
      (is true))))
