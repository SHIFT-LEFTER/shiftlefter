(ns shiftlefter.costume.browser-test
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.browser.errors :as browser-errors]
            [shiftlefter.costume.browser :as cbrowser]
            [shiftlefter.browser.protocol :as bp]))

;; -----------------------------------------------------------------------------
;; Mock Browser for Testing
;; -----------------------------------------------------------------------------

(defrecord MockBrowser [call-log-atom fail-atom]
  bp/IBrowser
  (open-to! [this url]
    (when @fail-atom
      (throw (ex-info "invalid session id" {:type :session-error})))
    (swap! call-log-atom conj [:open-to! url])
    this)

  (click! [this locator]
    (when @fail-atom
      (throw (ex-info "invalid session id" {:type :session-error})))
    (swap! call-log-atom conj [:click! locator])
    this)

  (doubleclick! [this locator]
    (when @fail-atom
      (throw (ex-info "invalid session id" {:type :session-error})))
    (swap! call-log-atom conj [:doubleclick! locator])
    this)

  (rightclick! [this locator]
    (when @fail-atom
      (throw (ex-info "invalid session id" {:type :session-error})))
    (swap! call-log-atom conj [:rightclick! locator])
    this)

  (move-to! [this locator]
    (when @fail-atom
      (throw (ex-info "invalid session id" {:type :session-error})))
    (swap! call-log-atom conj [:move-to! locator])
    this)

  (drag-to! [this from to]
    (when @fail-atom
      (throw (ex-info "invalid session id" {:type :session-error})))
    (swap! call-log-atom conj [:drag-to! from to])
    this)

  (fill! [this locator text]
    (when @fail-atom
      (throw (ex-info "invalid session id" {:type :session-error})))
    (swap! call-log-atom conj [:fill! locator text])
    this)

  (element-count [_this _locator]
    (when @fail-atom
      (throw (ex-info "invalid session id" {:type :session-error})))
    42)

  (get-text [_this _locator]
    (when @fail-atom
      (throw (ex-info "invalid session id" {:type :session-error})))
    "mock text")

  (get-url [_this]
    (when @fail-atom
      (throw (ex-info "invalid session id" {:type :session-error})))
    "https://mock.example.com")

  (get-title [_this]
    (when @fail-atom
      (throw (ex-info "invalid session id" {:type :session-error})))
    "Mock Title")

  (visible? [_this _locator]
    (when @fail-atom
      (throw (ex-info "invalid session id" {:type :session-error})))
    true)

  ;; --- Navigation (0.3.6) ---
  (go-back! [this]
    (when @fail-atom
      (throw (ex-info "invalid session id" {:type :session-error})))
    (swap! call-log-atom conj [:go-back!])
    this)
  (go-forward! [this]
    (when @fail-atom
      (throw (ex-info "invalid session id" {:type :session-error})))
    (swap! call-log-atom conj [:go-forward!])
    this)
  (refresh! [this]
    (when @fail-atom
      (throw (ex-info "invalid session id" {:type :session-error})))
    (swap! call-log-atom conj [:refresh!])
    this)

  ;; --- Scrolling (0.3.6) ---
  (scroll-to! [this locator]
    (when @fail-atom
      (throw (ex-info "invalid session id" {:type :session-error})))
    (swap! call-log-atom conj [:scroll-to! locator])
    this)
  (scroll-to-position! [this position]
    (when @fail-atom
      (throw (ex-info "invalid session id" {:type :session-error})))
    (swap! call-log-atom conj [:scroll-to-position! position])
    this)

  ;; --- Form Operations (0.3.6) ---
  (clear! [this locator]
    (when @fail-atom
      (throw (ex-info "invalid session id" {:type :session-error})))
    (swap! call-log-atom conj [:clear! locator])
    this)
  (select! [this locator text]
    (when @fail-atom
      (throw (ex-info "invalid session id" {:type :session-error})))
    (swap! call-log-atom conj [:select! locator text])
    this)
  (press-key! [this key-str]
    (when @fail-atom
      (throw (ex-info "invalid session id" {:type :session-error})))
    (swap! call-log-atom conj [:press-key! key-str])
    this)

  ;; --- Element Queries (0.3.6) ---
  (get-attribute [_this _locator _attribute]
    (when @fail-atom
      (throw (ex-info "invalid session id" {:type :session-error})))
    "mock-attr")
  (get-value [_this _locator]
    (when @fail-atom
      (throw (ex-info "invalid session id" {:type :session-error})))
    "mock-value")
  (enabled? [_this _locator]
    (when @fail-atom
      (throw (ex-info "invalid session id" {:type :session-error})))
    true)

  ;; --- Alerts (0.3.6) ---
  (accept-alert! [this]
    (when @fail-atom
      (throw (ex-info "invalid session id" {:type :session-error})))
    (swap! call-log-atom conj [:accept-alert!])
    this)
  (dismiss-alert! [this]
    (when @fail-atom
      (throw (ex-info "invalid session id" {:type :session-error})))
    (swap! call-log-atom conj [:dismiss-alert!])
    this)
  (get-alert-text [_this]
    (when @fail-atom
      (throw (ex-info "invalid session id" {:type :session-error})))
    "mock alert")

  ;; --- Window Management (0.3.6) ---
  (maximize-window! [this]
    (when @fail-atom
      (throw (ex-info "invalid session id" {:type :session-error})))
    (swap! call-log-atom conj [:maximize-window!])
    this)
  (set-window-size! [this width height]
    (when @fail-atom
      (throw (ex-info "invalid session id" {:type :session-error})))
    (swap! call-log-atom conj [:set-window-size! width height])
    this)
  (switch-to-next-window! [this]
    (when @fail-atom
      (throw (ex-info "invalid session id" {:type :session-error})))
    (swap! call-log-atom conj [:switch-to-next-window!])
    this)

  ;; --- Frames (0.3.6) ---
  (list-windows [this] (bp/list-windows this {}))
  (list-windows [_ _opts] [])
  (switch-to-window! [this _handle] this)
  (switch-to-window-at! [this rule]
    (swap! call-log-atom conj [:switch-to-window-at! rule])
    this)
  (switch-to-frame! [this locator]
    (when @fail-atom
      (throw (ex-info "invalid session id" {:type :session-error})))
    (swap! call-log-atom conj [:switch-to-frame! locator])
    this)
  (switch-to-main-frame! [this]
    (when @fail-atom
      (throw (ex-info "invalid session id" {:type :session-error})))
    (swap! call-log-atom conj [:switch-to-main-frame!])
    this)
  (query-all [_this scope locator]
    (when @fail-atom
      (throw (ex-info "invalid session id" {:type :session-error})))
    (swap! call-log-atom conj [:query-all scope locator])
    [])

  (query-all-pruned [_this scope locator boundary-css]
    (when @fail-atom
      (throw (ex-info "invalid session id" {:type :session-error})))
    (swap! call-log-atom conj [:query-all-pruned scope locator boundary-css])
    [])

  (computed-identity [_this target declared]
    (when @fail-atom
      (throw (ex-info "invalid session id" {:type :session-error})))
    (swap! call-log-atom conj [:computed-identity target declared])
    {:outcome :absent})

  (type! [this locator text]
    (when @fail-atom
      (throw (ex-info "invalid session id" {:type :session-error})))
    (swap! call-log-atom conj [:type! locator text])
    this))

(defn make-mock-browser
  "Create a mock browser for testing.
   Returns [browser call-log-atom fail-atom]"
  []
  (let [call-log (atom [])
        fail (atom false)
        browser (->MockBrowser call-log fail)]
    [browser call-log fail]))

;; -----------------------------------------------------------------------------
;; Session Error Detection Tests
;; -----------------------------------------------------------------------------

(deftest session-error-detection-test
  (testing "detects 'invalid session id' errors"
    (is (true? (#'cbrowser/session-error? (ex-info "invalid session id" {})))))

  (testing "detects 'session not found' errors"
    (is (true? (#'cbrowser/session-error? (ex-info "session not found" {})))))

  (testing "detects 'no such session' errors"
    (is (true? (#'cbrowser/session-error? (ex-info "no such session" {})))))

  (testing "doesn't match other errors"
    (is (false? (#'cbrowser/session-error? (ex-info "element not found" {}))))
    (is (false? (#'cbrowser/session-error? (ex-info "timeout" {}))))))

;; -----------------------------------------------------------------------------
;; CostumeBrowser Normal Operation Tests
;; -----------------------------------------------------------------------------

(deftest costume-browser-normal-operation-test
  (testing "operations pass through to underlying browser"
    (let [[mock-browser call-log _fail] (make-mock-browser)
          reconnect-fn (fn [_] nil)  ;; Won't be called
          pb (cbrowser/make-costume-browser mock-browser :test reconnect-fn)]

      (bp/open-to! pb "https://example.com")
      (bp/click! pb {:q {:css "button"}})
      (bp/fill! pb {:q {:id "input"}} "hello")

      (is (= [[:open-to! "https://example.com"]
              [:click! {:q {:css "button"}}]
              [:fill! {:q {:id "input"}} "hello"]]
             @call-log)))))

(deftest costume-browser-element-count-test
  (testing "element-count returns result from underlying browser"
    (let [[mock-browser _ _] (make-mock-browser)
          reconnect-fn (fn [_] nil)
          pb (cbrowser/make-costume-browser mock-browser :test reconnect-fn)]

      (is (= 42 (bp/element-count pb {:q {:css "div"}}))))))

;; -----------------------------------------------------------------------------
;; CostumeBrowser Reconnection Tests
;; -----------------------------------------------------------------------------

(deftest costume-browser-reattaches-on-a-dead-session-and-never-runs-a-change-twice
  ;; sl-192q: before, the click ran again on the new session.
  (testing "a change on a dead session: reattached, not run again, unobserved"
    (let [[mock-browser-1 call-log-1 fail-1] (make-mock-browser)
          [mock-browser-2 call-log-2 _fail-2] (make-mock-browser)
          reconnect-called (atom false)
          reconnect-fn (fn [subject]
                         (reset! reconnect-called true)
                         (is (= :test-subject subject))
                         mock-browser-2)
          pb (cbrowser/make-costume-browser mock-browser-1 :test-subject reconnect-fn)]

      ;; First call succeeds
      (bp/open-to! pb "https://example.com")
      (is (= [[:open-to! "https://example.com"]] @call-log-1))

      ;; Now make the browser fail
      (reset! fail-1 true)

      (let [e (try (bp/click! pb {:q {:css "button"}}) nil
                   (catch clojure.lang.ExceptionInfo e e))]
        (is (true? @reconnect-called))
        (is (= [] @call-log-2) "the click was NOT run on the new browser")
        (is (= :costume/connection-dropped (:type (ex-data e))))
        (is (= :observation (:error/class (ex-data e))) "unobserved (exit 4), not a product failure")
        (is (true? (:reattached? (ex-data e))))
        (is (str/includes? (ex-message e) "dropped during click! {:q {:css \"button\"}}"))
        (is (str/includes? (ex-message e) "not retried"))
        (is (= "invalid session id" (ex-message (ex-cause e))) "the cause is the original"))
      (testing "the next op runs on the reattached browser"
        (bp/click! pb {:q {:css "next"}})
        (is (= [[:click! {:q {:css "next"}}]] @call-log-2))))))

(deftest a-read-only-look-on-a-dead-session-reattaches-and-looks-again
  (let [[b1 _ fail-1] (make-mock-browser)
        [b2 _ _] (make-mock-browser)
        reconnects (atom 0)
        pb (cbrowser/make-costume-browser b1 :t (fn [_] (swap! reconnects inc) b2))]
    (reset! fail-1 true)
    (is (= 42 (bp/element-count pb {:q {:css "div"}})))
    (is (= 1 @reconnects))))

(deftest costume-browser-refused-navigation-classifies-without-a-reconnect
  ;; sl-q1q6 (Warden W11): a refused navigation on a costume is an
  ;; :etaoin/http-error, which session-error? matches — the costume first
  ;; rebuilds its session and retries ONCE; the navigation step's
  ;; classify-navigation then classifies the RETRY's throw. Pre-existing
  ;; predicate, recorded consequence: one reconnect per dead-SUT navigation,
  ;; the classification still lands.
  ;; sl-192q: a refused navigation is ChromeDriver's ANSWER from a live
  ;; session, so there is no reconnect at all now; the classification
  ;; lands on the first throw.
  (testing "no reconnect; the refused answer is classified :observation"
    (let [refused (fn [url]
                    (ex-info "throw+: {...}"
                             {:type :etaoin/http-error :status 500
                              :response {:value {:error "unknown error"
                                                 :message (str "unknown error: net::ERR_CONNECTION_REFUSED "
                                                               url)}}}))
          ;; Only open-to! matters here — the other protocol methods are
          ;; never reached (a partial reify is the honest mock).
          dead-browser (fn [] #_{:clj-kondo/ignore [:missing-protocol-method]}
                         (reify bp/IBrowser
                           (open-to! [_ url] (throw (refused url)))))
          reconnects (atom 0)
          reconnect-fn (fn [_] (swap! reconnects inc) (dead-browser))
          pb (cbrowser/make-costume-browser (dead-browser) :test-subject reconnect-fn)
          url "http://127.0.0.1:59999/nope"
          thrown (try (browser-errors/classify-navigation #(bp/open-to! pb url) url)
                      nil
                      (catch clojure.lang.ExceptionInfo e e))]
      (is (= 0 @reconnects) "an answer, not a dead session: no rebuild")
      (is (some? thrown))
      (is (= :observation (:error/class (ex-data thrown))))
      (is (= "ERR_CONNECTION_REFUSED" (:net-error (ex-data thrown))))
      (is (str/starts-with? (ex-message thrown) "SUT unreachable: ERR_CONNECTION_REFUSED")))))

(deftest costume-browser-reconnect-failure-test
  (testing "surfaces original error when reconnect fails"
    (let [[mock-browser _ fail] (make-mock-browser)
          reconnect-fn (fn [_] nil)  ;; Reconnect fails (returns nil)
          pb (cbrowser/make-costume-browser mock-browser :test reconnect-fn)]

      ;; Make browser fail
      (reset! fail true)

      ;; A change: connection-dropped, saying the reattach failed, the
      ;; original as its cause.
      (let [e (try (bp/open-to! pb "https://example.com") nil
                   (catch clojure.lang.ExceptionInfo e e))]
        (is (str/includes? (ex-message e) "not reattached"))
        (is (false? (:reattached? (ex-data e))))
        (is (= "invalid session id" (ex-message (ex-cause e))))))
    (testing "a look whose reattach fails surfaces the original error"
      (let [[mock-browser _ fail] (make-mock-browser)
            pb (cbrowser/make-costume-browser mock-browser :test (fn [_] nil))]
        (reset! fail true)
        (is (thrown-with-msg? Exception #"invalid session id"
              (bp/element-count pb {:q {:css "div"}})))))))

(deftest costume-browser-non-session-error-not-retried-test
  (testing "non-session errors are not retried"
    (let [call-log (atom [])
          fail-with-other (atom false)
          mock-browser (reify bp/IBrowser
                         (open-to! [this _url]
                           (when @fail-with-other
                             (throw (ex-info "element not found" {})))
                           (swap! call-log conj :open)
                           this)
                         (click! [this _loc] this)
                         (doubleclick! [this _loc] this)
                         (rightclick! [this _loc] this)
                         (move-to! [this _loc] this)
                         (drag-to! [this _from _to] this)
                         (fill! [this _loc _text] this)
                         (element-count [_this _loc] 0)
                         (get-text [_this _loc] "")
                         (get-url [_this] "")
                         (get-title [_this] "")
                         (visible? [_this _loc] false)
                         ;; Navigation (0.3.6)
                         (go-back! [this] this)
                         (go-forward! [this] this)
                         (refresh! [this] this)
                         ;; Scrolling
                         (scroll-to! [this _loc] this)
                         (scroll-to-position! [this _pos] this)
                         ;; Form Operations
                         (clear! [this _loc] this)
                         (select! [this _loc _text] this)
                         (press-key! [this _key] this)
                         ;; Element Queries
                         (get-attribute [_this _loc _attr] "")
                         (get-value [_this _loc] "")
                         (enabled? [_this _loc] true)
                         ;; Alerts
                         (accept-alert! [this] this)
                         (dismiss-alert! [this] this)
                         (get-alert-text [_this] "")
                         ;; Window Management
                         (maximize-window! [this] this)
                         (set-window-size! [this _w _h] this)
                         (switch-to-next-window! [this] this)
                         ;; Frames
                         (list-windows [this] (bp/list-windows this {}))
                         (list-windows [_ _opts] [])
                         (switch-to-window! [this _handle] this)
                         (switch-to-window-at! [this _rule] this)
                         (switch-to-frame! [this _loc] this)
                         (switch-to-main-frame! [this] this)
                         ;; Element handles & scoped find
                         (query-all [_this _scope _loc] [])
                         (query-all-pruned [_this _scope _loc _b] [])
                         (computed-identity [_this _target _declared] {:outcome :absent})
  (type! [this _locator _text] this))
          reconnect-called (atom false)
          reconnect-fn (fn [_]
                         (reset! reconnect-called true)
                         mock-browser)
          pb (cbrowser/make-costume-browser mock-browser :test reconnect-fn)]

      (reset! fail-with-other true)

      ;; Should throw without trying to reconnect
      (is (thrown-with-msg? Exception #"element not found"
            (bp/open-to! pb "https://example.com")))

      ;; Reconnect should NOT have been called
      (is (false? @reconnect-called)))))

;; -----------------------------------------------------------------------------
;; Underlying Browser Access Test
;; -----------------------------------------------------------------------------

(deftest underlying-browser-test
  (testing "can access underlying browser"
    (let [[mock-browser _ _] (make-mock-browser)
          pb (cbrowser/make-costume-browser mock-browser :test (fn [_] nil))]

      (is (= mock-browser (cbrowser/underlying-browser pb))))))

;; -----------------------------------------------------------------------------
;; session-error? (sl-jxi) — must NOT reconnect on transient DOM errors
;; -----------------------------------------------------------------------------

(def ^:private session-error?
  #'cbrowser/session-error?)

(deftest session-error-excludes-transient-dom-errors
  (testing "genuine session/connection death IS a session error → reconnect"
    (is (session-error? (ex-info "invalid session id" {:type :etaoin/http-error})))
    (is (session-error? (ex-info "Connection refused" {})))
    (is (session-error? (ex-info "x" {:type :etaoin/http-ex}))))

  (testing "a transient DOM error is NOT a session error (sl-jxi drift fix)"
    ;; etaoin surfaces stale-element as the SAME :etaoin/http-error type as a
    ;; dead session; the bare type check used to force a wasteful reconnect.
    (is (not (session-error?
              (ex-info "stale" {:type :etaoin/http-error
                                :response {:value {:error "stale element reference"}}})))
        "stale-element http-error retries in place, not a reconnect")
    (is (not (session-error?
              (ex-info "Node with given id does not belong to the document"
                       {:type :etaoin/http-error})))
        "sl-bnk inspector error is a live-session retry, not a dead session")))

;; -----------------------------------------------------------------------------
;; sl-192q: only a genuinely dead connection reconnects
;; -----------------------------------------------------------------------------

(defn- driver-answer
  "ChromeDriver's answer `code`, composed at the boundary as the costume
   layer sees it."
  [code]
  (browser-errors/driver-failure
   (ex-info "throw+: {...}" {:type :etaoin/http-error :status 400
                              :response {:value {:error code :message (str code ": as said")}}})
   :click! {:css "#b"}))

(defn- throwing-browser
  "A browser whose every change and look throws `e`; counts the calls."
  [e calls]
  #_{:clj-kondo/ignore [:missing-protocol-method]}
  (reify bp/IBrowser
    (click! [_ _] (swap! calls inc) (throw e))
    (open-to! [_ _] (swap! calls inc) (throw e))
    (element-count [_ _] (swap! calls inc) (throw e))))

(deftest a-driver-answer-is-passed-through-with-no-reconnect
  (doseq [code ["element click intercepted" "element not interactable" "no such alert"
                "invalid selector" "unexpected alert open" "no such window" "timeout"
                "invalid element state" "unknown error"]]
    (testing code
      (let [e (driver-answer code)
            calls (atom 0)
            reconnects (atom 0)
            pb (cbrowser/make-costume-browser (throwing-browser e calls) :t
                                              (fn [_] (swap! reconnects inc) nil))]
        (is (identical? e (try (bp/click! pb {:css "#b"}) nil (catch Exception x x))) "the same answer, untouched")
        (is (identical? e (try (bp/element-count pb {:css "#b"}) nil (catch Exception x x))))
        (is (= 0 @reconnects))
        (is (= 2 @calls) "each op ran once")))))

(deftest what-counts-as-a-dead-connection
  (testing "dead"
    (doseq [said ["invalid session id: session deleted as the browser has closed the connection"
                  "chrome not reachable" "disconnected: not connected to DevTools"
                  "no such session" "session not found"]]
      (is (session-error? (ex-info "throw+" {:type :etaoin/http-error
                                              :response {:value {:error "unknown error" :message said}}}))
          said))
    (is (session-error? (driver-answer "invalid session id")))
    (is (session-error? (ex-info "transport" {:type :etaoin/http-ex}
                                 (java.net.ConnectException. "Connection refused")))))
  (testing "a transport timeout reached the driver: not dead"
    (is (not (session-error? (ex-info "transport" {:type :etaoin/http-ex}
                                      (java.net.SocketTimeoutException. "Read timed out")))))
    (is (not (session-error? (ex-info "transport" {:type :etaoin/http-ex}
                                      (java.net.http.HttpTimeoutException. "request timed out"))))))
  (testing "a bare :etaoin/http-error and a closed tab are answers"
    (is (not (session-error? (ex-info "x" {:type :etaoin/http-error}))))
    (is (not (session-error? (ex-info "no such window" {}))))
    (is (not (session-error? (driver-answer "no such window"))))))

;; -----------------------------------------------------------------------------
;; sl-iq8l: a closed Playwright PAGE is not a lost browser
;; -----------------------------------------------------------------------------

(deftest a-closed-page-is-not-a-lost-connection
  (require 'shiftlefter.webdriver.playwright.browser)
  (let [dead? @(resolve 'shiftlefter.webdriver.playwright.browser/dead-connection?)
        connected (atom true)
        said (ex-info "Target page, context or browser has been closed" {:type :playwright/error})]
    (with-redefs-fn {(resolve 'shiftlefter.webdriver.playwright.browser/costume-connected?)
                     (fn [_] @connected)}
      (fn []
        (testing "the browser still connected: the page closed; an answer, no reattach, run once"
          (let [calls (atom 0)
                reconnects (atom 0)
                pb (cbrowser/make-costume-browser (throwing-browser said calls) :t
                                                  (fn [_] (swap! reconnects inc) (throwing-browser said (atom 0)))
                                                  dead?)]
            (is (identical? said (try (bp/click! pb {:css "#b"}) nil (catch Exception x x))))
            (is (= 0 @reconnects))
            (is (= 1 @calls))))
        (testing "the browser disconnected: reattached, and the click is not run again"
          (reset! connected false)
          (let [second-calls (atom 0)
                pb (cbrowser/make-costume-browser (throwing-browser said (atom 0)) :t
                                                  (fn [_] (throwing-browser said second-calls))
                                                  dead?)
                e (try (bp/click! pb {:css "#b"}) nil (catch Exception x x))]
            (is (= :costume/connection-dropped (:type (ex-data e))))
            (is (= 0 @second-calls) "never re-run on the reattached browser's first tab")))))))

(deftest playwright-says-window-closed-when-only-the-page-closed
  (require 'shiftlefter.webdriver.playwright.browser)
  (let [under @(resolve 'shiftlefter.webdriver.playwright.browser/page-closed-under)
        browser (reify com.microsoft.playwright.Browser (isConnected [_] true))
        page (fn [closed?] (reify com.microsoft.playwright.Page (isClosed [_] closed?)))
        said (com.microsoft.playwright.PlaywrightException. "Target page, context or browser has been closed")
        run (fn [closed?] (try (under {:browser browser :current-page (atom (page closed?))}
                                      :click! {:css "#b"} #(throw said))
                               nil (catch Exception x x)))]
    (let [e (run true)]
      (is (= :browser/window-closed (:type (ex-data e))))
      (is (not (str/includes? (ex-message e) "browser has been closed"))))
    (is (identical? said (run false)) "the page is open: passed on as said")))
