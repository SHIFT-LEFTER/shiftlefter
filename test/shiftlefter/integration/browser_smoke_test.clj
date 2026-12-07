(ns shiftlefter.integration.browser-smoke-test
  "Live integration tests for browser functionality.

   These tests require a running ChromeDriver instance and are SKIPPED
   by default. To run them:

     SHIFTLEFTER_LIVE_WEBDRIVER=1 ./bin/kaocha

   Or run just the integration tests:

     SHIFTLEFTER_LIVE_WEBDRIVER=1 ./bin/kaocha --focus :integration"
  (:require [clojure.test :refer [deftest is testing use-fixtures]]
            [shiftlefter.webdriver.etaoin.session :as session]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.browser.locators :as locators]
            [shiftlefter.demo.fixture.login]
            [shiftlefter.demo.fixture.server :as fixture-server]
            [shiftlefter.repl :as repl]
            [shiftlefter.stepengine.registry :as registry]))

;; -----------------------------------------------------------------------------
;; Test Gating
;; -----------------------------------------------------------------------------

(def ^:private live-webdriver?
  "True if live webdriver tests should run."
  (some? (System/getenv "SHIFTLEFTER_LIVE_WEBDRIVER")))

(def ^:private webdriver-url
  "WebDriver URL for integration tests."
  (or (System/getenv "SHIFTLEFTER_WEBDRIVER_URL")
      "http://127.0.0.1:9515"))

;; -----------------------------------------------------------------------------
;; Bundled fixture server (zero external network, sl-1dx8)
;; -----------------------------------------------------------------------------
;; The full-browser-workflow test used to open example.com and pin "exactly
;; one <h1>"; example.com dropped its <h1> (sl-8mfn) and the pin went red.
;; It now opens the bundled fixture server's /login page on 127.0.0.1 at an
;; OS-assigned port. What /login actually renders (demo.fixture.login):
;; <title>Login</title>, one <h1>, two <input>s (username, password), one
;; <button>, and NO <a> at all — so the link pin is `zero`, which also
;; exercises element-count's empty path.

(def ^:private fixture-base-url (atom nil))

(defn- fixture-url
  "Absolute URL of a fixture page: (fixture-url \"/login\")."
  [path]
  (str @fixture-base-url path))

(defn- fixture-server-fixture [f]
  (if live-webdriver?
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

;; -----------------------------------------------------------------------------
;; Etaoin Browser Implementation (for integration tests)
;; -----------------------------------------------------------------------------

(defrecord EtaoinBrowser [driver]
  bp/IBrowser
  (open-to! [this url]
    (require '[etaoin.api :as eta])
    ((resolve 'etaoin.api/go) driver url)
    this)
  (click! [this locator]
    (require '[etaoin.api :as eta])
    ((resolve 'etaoin.api/click) driver (:q locator))
    this)
  (doubleclick! [this locator]
    (require '[etaoin.api :as eta])
    ((resolve 'etaoin.api/double-click) driver (:q locator))
    this)
  (rightclick! [this _locator]
    ;; Etaoin doesn't have direct right-click, use actions
    this)
  (move-to! [this locator]
    (require '[etaoin.api :as eta])
    ((resolve 'etaoin.api/mouse-move-to) driver (:q locator))
    this)
  (drag-to! [this _from _to]
    ;; Simplified - real impl would use actions API
    this)
  (fill! [this locator text]
    (require '[etaoin.api :as eta])
    ((resolve 'etaoin.api/fill) driver (:q locator) text)
    this)
  (element-count [_this locator]
    (require '[etaoin.api :as eta])
    (count ((resolve 'etaoin.api/query-all) driver (:q locator))))

  (get-text [_this locator]
    (require '[etaoin.api :as eta])
    ((resolve 'etaoin.api/get-element-text) driver (:q locator)))

  (get-url [_this]
    (require '[etaoin.api :as eta])
    ((resolve 'etaoin.api/get-url) driver))

  (get-title [_this]
    (require '[etaoin.api :as eta])
    ((resolve 'etaoin.api/get-title) driver))

  (visible? [_this locator]
    (require '[etaoin.api :as eta])
    (try
      ((resolve 'etaoin.api/displayed?) driver (:q locator))
      (catch Exception _ false)))

  ;; --- Navigation (0.3.6) ---
  (go-back! [this]
    (require '[etaoin.api :as eta])
    ((resolve 'etaoin.api/back) driver)
    this)
  (go-forward! [this]
    (require '[etaoin.api :as eta])
    ((resolve 'etaoin.api/forward) driver)
    this)
  (refresh! [this]
    (require '[etaoin.api :as eta])
    ((resolve 'etaoin.api/refresh) driver)
    this)

  ;; --- Scrolling ---
  (scroll-to! [this locator]
    (require '[etaoin.api :as eta])
    ((resolve 'etaoin.api/scroll-query) driver (:q locator))
    this)
  (scroll-to-position! [this position]
    (require '[etaoin.api :as eta])
    (case position
      :top ((resolve 'etaoin.api/scroll-top) driver)
      :bottom ((resolve 'etaoin.api/scroll-bottom) driver))
    this)

  ;; --- Form Operations ---
  (clear! [this locator]
    (require '[etaoin.api :as eta])
    ((resolve 'etaoin.api/clear) driver (:q locator))
    this)
  (select! [this locator text]
    (require '[etaoin.api :as eta])
    ((resolve 'etaoin.api/select) driver (:q locator) text)
    this)
  (press-key! [this key-str]
    (require '[etaoin.api :as eta])
    ((resolve 'etaoin.api/fill-active) driver key-str)
    this)

  ;; --- Element Queries ---
  (get-attribute [_this locator attribute]
    (require '[etaoin.api :as eta])
    ((resolve 'etaoin.api/get-element-attr) driver (:q locator) (keyword attribute)))
  (get-value [_this locator]
    (require '[etaoin.api :as eta])
    ((resolve 'etaoin.api/get-element-value) driver (:q locator)))
  (enabled? [_this locator]
    (require '[etaoin.api :as eta])
    (try
      ((resolve 'etaoin.api/enabled?) driver (:q locator))
      (catch Exception _ false)))

  ;; --- Alerts ---
  (accept-alert! [this]
    (require '[etaoin.api :as eta])
    ((resolve 'etaoin.api/accept-alert) driver)
    this)
  (dismiss-alert! [this]
    (require '[etaoin.api :as eta])
    ((resolve 'etaoin.api/dismiss-alert) driver)
    this)
  (get-alert-text [_this]
    (require '[etaoin.api :as eta])
    ((resolve 'etaoin.api/get-alert-text) driver))

  ;; --- Window Management ---
  (maximize-window! [this]
    (require '[etaoin.api :as eta])
    ((resolve 'etaoin.api/maximize) driver)
    this)
  (set-window-size! [this width height]
    (require '[etaoin.api :as eta])
    ((resolve 'etaoin.api/set-window-size) driver width height)
    this)
  (switch-to-next-window! [this]
    (require '[etaoin.api :as eta])
    ((resolve 'etaoin.api/switch-window-next) driver)
    this)

  ;; --- Frames ---
  (list-windows [this] (bp/list-windows this {}))
  (list-windows [_ _opts] [])
  (switch-to-window! [this _handle] this)
  (switch-to-window-at! [this _rule] this)
  (switch-to-frame! [this locator]
    (require '[etaoin.api :as eta])
    ((resolve 'etaoin.api/switch-frame) driver (:q locator))
    this)
  (switch-to-main-frame! [this]
    (require '[etaoin.api :as eta])
    ((resolve 'etaoin.api/switch-frame-top) driver)
    this)
  (query-all [_this scope locator]
    (require '[etaoin.api :as eta])
    (let [q (:q locator)
          ids (if (and (map? scope) (:el scope))
                ((resolve 'etaoin.api/query-all-from) driver (:el scope) q)
                ((resolve 'etaoin.api/query-all) driver q))]
      (mapv (fn [id] {:el id}) ids)))
  ;; Smoke test doesn't exercise §8.1 pruning — mirror query-all (boundary
  ;; ignored). The real fused filter is covered by the example-05 e2e.
  (query-all-pruned [this scope locator _boundary-css]
    (bp/query-all this scope locator))

  ;; Identity read (sl-37b2): the smoke stub declares nothing, so this is
  ;; never reached; the honest answer if it were.
  (computed-identity [_this _target _declared] {:outcome :absent})
  (type! [this _locator _text] this))

;; -----------------------------------------------------------------------------
;; Integration Tests
;; -----------------------------------------------------------------------------

(deftest ^:integration full-browser-workflow-test
  (if live-webdriver?
    (testing "Full browser workflow: create → navigate → query → close"
      (let [driver (session/make-driver webdriver-url)
            create-result (session/create-session! driver)]
        (is (:ok create-result) "Session creation should succeed")

        (when (:ok create-result)
          (let [attached-driver (:ok create-result)
                etaoin-driver (:etaoin-driver create-result)
                browser (->EtaoinBrowser etaoin-driver)]
            (try
              ;; Navigate to the bundled fixture server's login page
              (bp/open-to! browser (fixture-url "/login"))

              ;; Query - /login renders exactly one <h1> and two <input>s
              (let [h1-count (bp/element-count browser (locators/resolve-locator {:css "h1"}))]
                (is (= 1 h1-count) "/login should have exactly 1 h1"))
              (let [input-count (bp/element-count browser (locators/resolve-locator {:css "input"}))]
                (is (= 2 input-count) "/login should have exactly 2 inputs (username, password)"))

              ;; Query links - /login has none; element-count must say zero, not fail
              (let [link-count (bp/element-count browser (locators/resolve-locator {:css "a"}))]
                (is (zero? link-count) "/login has no links"))

              (finally
                ;; Always cleanup
                (session/close-session! attached-driver)))))))
    (testing "skipped - no live webdriver"
      (is true "Integration test skipped"))))

(deftest ^:integration session-persistence-test
  (if live-webdriver?
    (testing "Session can be detached and reattached"
      (let [driver (session/make-driver webdriver-url)
            {:keys [ok]} (session/create-session! driver)]
        (when ok
          (try
            (let [session-id (:session ok)
                  ;; Detach (pure operation)
                  detached (session/detach ok)]
              (is (nil? (:session detached)) "Detached driver has no session")

              ;; Reattach
              (let [reattached (session/attach detached session-id)]
                (is (= session-id (:session reattached)) "Reattached has same session")

                ;; Probe should succeed
                (let [probe-result (session/probe-session! reattached)]
                  (is (= :alive (:ok probe-result)) "Reattached session is alive"))))
            (finally
              (session/close-session! ok))))))
    (testing "skipped - no live webdriver"
      (is true "Integration test skipped"))))

(deftest ^:integration repl-browser-workflow-test
  (if live-webdriver?
    (testing "REPL workflow with browser stepdefs"
      ;; Clear-then-reload — :reload alone re-runs defstep forms and
      ;; the registry rejects duplicates if the ns was previously loaded.
      (registry/clear-registry!)
      (require 'shiftlefter.stepdefs.browser :reload)

      (let [driver (session/make-driver webdriver-url)
            result (session/create-session! driver)
            ok (:ok result)]
        (when ok
          (try
            ;; This test validates the REPL integration but doesn't
            ;; actually use the REPL free mode because that requires
            ;; browser capability to already be in context
            (is (some? ok) "Driver created successfully")
            (is (some? (:etaoin-driver result)) "Etaoin driver available")
            (finally
              (registry/clear-registry!)
              (session/close-session! ok))))))
    (testing "skipped - no live webdriver"
      (is true "Integration test skipped"))))

;; -----------------------------------------------------------------------------
;; Unit Test Coverage Verification
;; -----------------------------------------------------------------------------

(deftest locator-resolution-coverage-test
  (testing "Locator resolution is comprehensively tested"
    ;; Map forms
    (is (= {:q {:css "#x"}} (locators/resolve-locator {:css "#x"})))
    (is (= {:q {:xpath "//div"}} (locators/resolve-locator {:xpath "//div"})))
    (is (= {:q {:id "foo"}} (locators/resolve-locator {:id "foo"})))

    ;; Vector forms
    (is (= {:q {:css "#x"}} (locators/resolve-locator [:css "#x"])))

    ;; Passthrough
    (is (= {:q "#x"} (locators/resolve-locator "#x")))
    (is (= {:q :foo} (locators/resolve-locator :foo)))

    ;; Invalid
    (is (:errors (locators/resolve-locator {:invalid "x"})))
    (is (:errors (locators/resolve-locator [:invalid "x"])))
    (is (:errors (locators/resolve-locator 123)))))

(deftest session-pure-semantics-test
  (testing "attach/detach are pure operations"
    (let [driver {:webdriver-url "http://localhost:9515"}
          attached (session/attach driver "abc123")
          detached (session/detach attached)]
      ;; Attach adds session
      (is (= "abc123" (:session attached)))
      (is (= "http://localhost:9515" (:webdriver-url attached)))

      ;; Detach removes session
      (is (nil? (:session detached)))
      (is (= "http://localhost:9515" (:webdriver-url detached)))

      ;; Original unchanged
      (is (nil? (:session driver))))))

(deftest repl-lifecycle-coverage-test
  (testing "REPL lifecycle semantics verified"
    ;; These tests verify the mechanics work; actual browser interaction
    ;; is tested in the integration tests above
    (repl/clear!)

    ;; reset-ctxs! returns actions
    (let [actions (repl/reset-ctxs!)]
      (is (vector? actions)))))

;; -----------------------------------------------------------------------------
;; Costume Integration Tests
;; -----------------------------------------------------------------------------
;; These require SHIFTLEFTER_LIVE_CHROME=1 (Chrome installed, no ChromeDriver)

(def ^:private live-chrome?
  "True if live Chrome tests should run."
  (some? (System/getenv "SHIFTLEFTER_LIVE_CHROME")))

(deftest ^:integration costume-lifecycle-test
  (if live-chrome?
    (let [costume-name (keyword (str "test-" (System/currentTimeMillis)))]
      (require '[shiftlefter.costume :as costume])
      (try
        (testing "init-costume! launches Chrome WITHOUT attaching (launch-only)"
          (let [result ((resolve 'shiftlefter.costume/init-costume!) costume-name)]
            (is (= :launched (:status result)) (str "Failed: " result))
            (is (integer? (:port result)))
            (is (integer? (:pid result)))
            (is (not (contains? result :browser)) "init must not attach a browser")))

        (testing "list-costumes shows the costume as alive"
          (let [costumes ((resolve 'shiftlefter.costume/list-costumes))
                our-costume (first (filter #(= (name costume-name) (:name %)) costumes))]
            (is (some? our-costume))
            (is (= :alive (:status our-costume)))))

        (testing "destroy-costume! refuses while Chrome is live, then force-kills (sl-7q7w)"
          (let [refused ((resolve 'shiftlefter.costume/destroy-costume!) costume-name)]
            (is (= :costume/browser-live (get-in refused [:error :type]))))
          (let [result ((resolve 'shiftlefter.costume/destroy-costume!)
                        costume-name {:force true})]
            (is (= :destroyed (:status result)))))

        (testing "costume no longer listed after destroy"
          (let [costumes ((resolve 'shiftlefter.costume/list-costumes))
                our-costume (first (filter #(= (name costume-name) (:name %)) costumes))]
            (is (nil? our-costume))))

        (finally
          ;; Cleanup in case test failed mid-way
          (try
            ((resolve 'shiftlefter.costume/destroy-costume!) costume-name {:force true})
            (catch Exception _)))))
    (testing "skipped - SHIFTLEFTER_LIVE_CHROME not set"
      (is true "Integration test skipped"))))
