(ns shiftlefter.browser.errors-test
  "Tests for the shared WebDriver error classifier (sl-jxi). Feeds synthetic
   exceptions shaped like etaoin 1.1.42's `:etaoin/http-error` ex-data
   (`{:type :etaoin/http-error :response {:value {:error <w3c-code>}}}`) and the
   legacy message-only surfaces, asserting each documented transient class is
   retryable and — critically — that non-transient errors are NOT (the
   over-match guard)."
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.browser.errors :as errors]))

(defn- http-error
  "A synthetic etaoin :etaoin/http-error carrying a W3C error code, matching the
   real ex-data shape (etaoin.impl.client)."
  [w3c-code]
  (ex-info (str "WebDriver error: " w3c-code)
           {:type :etaoin/http-error
            :status 404
            :response {:value {:error w3c-code
                               :message (str w3c-code " details")}}}))

;; -----------------------------------------------------------------------------
;; The adapter boundary (sl-u5gg)
;; -----------------------------------------------------------------------------

(def ^:private refused-dump
  "The REAL etaoin :etaoin/http-error map (sl-6qf6 fixture, placeholders)."
  (edn/read-string (slurp "test/fixtures/browser/refused-navigation-ex-data.edn")))

(defn- slingshot
  "An exception as etaoin throws it: slingshot's message IS the pr-str'd map."
  [m]
  (ex-info (str "throw+: " (pr-str m)) m))

(defn- no-such-element-dump []
  (assoc refused-dump
         :status 404
         :response {:value {:error "no such element"
                            :message "no such element: Unable to locate element: {\"method\":\"css selector\",\"selector\":\"#nope\"}\n  (Session info: chrome=153.0.8010.52)"
                            :stacktrace (get-in refused-dump [:response :value :stacktrace])}}))

(deftest driver-failure-composes-the-line-and-keeps-the-map-under-raw
  (let [dump (no-such-element-dump)
        e (errors/driver-failure (slingshot dump) :click! {:id "nope"})
        d (ex-data e)]
    (testing "message: op, target, W3C code, the driver's first line — never the dump"
      (is (= (str "click! {:id \"nope\"} — no such element: Unable to locate element: "
                  "{\"method\":\"css selector\",\"selector\":\"#nope\"}")
             (ex-message e))
          "the code is said once — chromedriver's own text already begins with it")
      (is (not (str/includes? (ex-message e) "Session info")) "the second line lives in :raw")
      (is (not (str/includes? (ex-message e) "throw+"))))
    (testing "the projection keeps what every predicate reads"
      (is (= :etaoin/http-error (:type d)))
      (is (= "no such element" (get-in d [:response :value :error])))
      (is (= 404 (:status d)))
      (is (= :click! (:op d)))
      (is (= {:id "nope"} (:target d)))
      (is (true? (:boundary d)))
      (is (not (contains? d :driver)) "the launch config is not at the top level")
      (is (not (contains? (get-in d [:response :value]) :stacktrace))))
    (testing ":raw is the whole original map, untouched"
      (is (= dump (:raw d)))
      (is (contains? (:raw d) :driver))
      (is (string? (get-in d [:raw :response :value :stacktrace]))))
    (testing "the original is the cause (the REPL recipe still works)"
      (is (= dump (ex-data (ex-cause e)))))))

(deftest driver-failure-on-the-transport-edge
  (let [dump {:type :etaoin/http-ex :method :post :path "session/abc/url" :host "127.0.0.1" :port 9515
              :driver {:args ["chromedriver"]} :payload {:url "http://x/"}}
        cause (java.net.ConnectException. "Connection refused")
        e (errors/driver-failure (ex-info (str "throw+: " (pr-str dump)) dump cause) :open-to! "http://x/")
        d (ex-data e)]
    (is (= "open-to! \"http://x/\" — driver transport error (POST session/abc/url): Connection refused"
           (ex-message e)))
    (is (= :etaoin/http-ex (:type d)) "observation-error? still sees the edge")
    (is (errors/observation-error? e))
    (is (= "Connection refused" (:cause-message d)))
    (is (= dump (:raw d)))
    (testing "the 6qf6 classifier downstream keeps the composed cause text and :raw"
      (let [c (try (errors/classify-observation (fn [] (throw e))) nil
                   (catch clojure.lang.ExceptionInfo ce ce))]
        (is (= "Driver unreachable: POST session/abc/url to 127.0.0.1:9515 threw — Connection refused"
               (ex-message c)))
        (is (= :observation (:error/class (ex-data c))))
        (is (= dump (:raw (ex-data c))) "the allowlist carries the boundary keys through")
        (is (not (contains? (ex-data c) :driver)))))))

(deftest unreachable-net-error-reads-both-backends
  ;; sl-c809 pin P1: one closed set, two spellings — ChromeDriver's W3C
  ;; answer and Playwright's goto throw (`net::ERR_CONNECTION_REFUSED at
  ;; http://…`), each through the adapter boundary's composed error.
  (let [etaoin (errors/driver-failure
                (ex-info "throw+" {:type :etaoin/http-error :status 500
                                   :response {:value {:error "unknown error"
                                                      :message "unknown error: net::ERR_CONNECTION_REFUSED\n  (Session info: chrome=157)"}}})
                :open-to! "http://localhost:4200/editor")
        pw (errors/driver-failure
            (com.microsoft.playwright.PlaywrightException. "Error {\n  message='net::ERR_CONNECTION_REFUSED at http://localhost:4200/editor\n  name='Error\n}")
            :open-to! "http://localhost:4200/editor")
        served (errors/driver-failure
                (ex-info "throw+" {:type :etaoin/http-error :status 404
                                   :response {:value {:error "no such element" :message "no such element: Unable to locate"}}})
                :click! {:css "#x"})]
    (is (= "ERR_CONNECTION_REFUSED" (errors/unreachable-net-error etaoin)))
    (is (= "ERR_CONNECTION_REFUSED" (errors/unreachable-net-error pw)))
    (is (nil? (errors/unreachable-net-error served)) "an answer about an element is not a dead app")
    (is (nil? (errors/unreachable-net-error (ex-info "plain" {}))))
    (testing "classify-navigation labels both :observation"
      (doseq [e [etaoin pw]]
        (let [thrown (try (errors/classify-navigation #(throw e) "http://localhost:4200/editor") nil
                          (catch clojure.lang.ExceptionInfo t t))]
          (is (= :observation (:error/class (ex-data thrown))))
          (is (= "SUT unreachable: ERR_CONNECTION_REFUSED for http://localhost:4200/editor" (ex-message thrown))))))))

(deftest driver-failure-playwright-shape
  (let [cls (try (Class/forName "com.microsoft.playwright.PlaywrightException") (catch Throwable _ nil))]
    (if-not cls
      (is true "pending: Playwright not on this classpath")
      (let [full "Timeout 30000ms exceeded.\n=========================== logs ===========================\nwaiting for locator('#nope')\n============================================================"
            pe (.newInstance (.getConstructor ^Class cls (into-array Class [String])) (object-array [full]))
            e (errors/driver-failure pe :click! {:css "#nope"})
            d (ex-data e)]
        (is (errors/driver-exception? pe))
        (is (= "click! {:css \"#nope\"} — PlaywrightException: Timeout 30000ms exceeded." (ex-message e)))
        (is (= :playwright/error (:type d)))
        (is (= {:class "com.microsoft.playwright.PlaywrightException" :message full} (:raw d)))
        (is (true? (:boundary d)))))))

(deftest an-interrupt-crosses-the-boundary-as-it-is
  ;; sl-900i: an interrupt is a request to stop, never a driver failure —
  ;; etaoin's :etaoin/http-ex around a channel the interrupt closed would
  ;; otherwise be composed into a transport error and read as unobserved
  (doseq [[label t] [["bare" (InterruptedException. "sleep interrupted")]
                     ["inside etaoin's http-ex" (ex-info "throw+" {:type :etaoin/http-ex}
                                                         (java.nio.channels.ClosedByInterruptException.))]]]
    (testing label
      (let [out (try (errors/at-boundary :get-text! {:q {:css "#x"}} (fn [] (throw t))) nil
                     (catch Exception e e))
            flag (Thread/interrupted)]
        (is (identical? t out) "rethrown untouched, not composed")
        (is flag "the thread's interrupt flag is set again")))))

(deftest at-boundary-rewrites-only-driver-exceptions
  (testing "our own ex-info passes through untouched"
    (let [ours (ex-info "no such element: #x" {:type :browser/no-such-element})
          out (try (errors/at-boundary :click! {:q {:css "#x"}} (fn [] (throw ours))) nil
                   (catch clojure.lang.ExceptionInfo e e))]
      (is (identical? ours out))))
  (testing "a plain Java exception passes through untouched"
    (is (thrown? IllegalStateException
                 (errors/at-boundary :click! nil (fn [] (throw (IllegalStateException. "x")))))))
  (testing "a value comes back as is"
    (is (= 7 (errors/at-boundary :get-text nil (fn [] 7)))))
  (testing "a driver exception comes out composed"
    (let [out (try (errors/at-boundary :click! {:id "nope"} (fn [] (throw (slingshot (no-such-element-dump))))) nil
                   (catch clojure.lang.ExceptionInfo e e))]
      (is (errors/boundary-error? out))
      (is (= (no-such-element-dump) (:raw (ex-data out)))))))

(deftest nested-boundaries-are-idempotent
  ;; Tower P1: the composed error keeps etaoin's :type, so a second boundary
  ;; (CostumeBrowser over an adapter; a helper re-entering an adapter method)
  ;; must recognize it and pass it through — one :raw, never :raw of :raw.
  (let [dump (no-such-element-dump)
        once (fn [] (errors/at-boundary :click! {:id "nope"} (fn [] (throw (slingshot dump)))))
        out (try (errors/at-boundary :click! {:id "nope"} (fn [] (errors/at-boundary :click! {:id "nope"} once))) nil
                 (catch clojure.lang.ExceptionInfo e e))
        d (ex-data out)]
    (is (= dump (:raw d)) "one :raw — the original map")
    (is (not (contains? (:raw d) :raw)) "never a :raw of a :raw")
    (is (not (contains? (:raw d) :boundary)))
    (is (= dump (ex-data (ex-cause out))) "the cause is still etaoin's own exception, one level down")
    (is (not (errors/driver-exception? out)) "a composed error is not a driver exception")))

(deftest predicates-hold-on-the-composed-error
  (let [composed (errors/driver-failure (slingshot (no-such-element-dump)) :click! {:id "nope"})
        stale (errors/driver-failure (slingshot (assoc-in (no-such-element-dump) [:response :value :error] "stale element reference"))
                                     :get-text {:id "x"})]
    (is (errors/transient-dom-error? composed))
    (is (errors/transient-dom-error? stale))
    (is (= "no such element" (errors/webdriver-error-code composed)))
    (is (not (errors/observation-error? composed)))))

(deftest without-raw-strips-both-placements
  (is (= {:type :etaoin/http-error :op :click!}
         (errors/without-raw {:type :etaoin/http-error :op :click! :raw {:driver 1}})))
  (is (= {:type :step/poll-timeout :last-error {:message "m" :data {}}}
         (errors/without-raw {:type :step/poll-timeout :last-error {:message "m" :data {} :raw {:driver 1}}})))
  (is (= "x" (errors/without-raw "x")) "non-map data passes through"))

(deftest with-ref-names-the-step-reference
  ;; sl-yk3l: the stepdef seam re-composes the boundary error with the
  ;; reference string the author typed; the adapter's resolved target stays
  ;; in parentheses and everything under the message stays as it was.
  (let [composed (errors/driver-failure (slingshot (no-such-element-dump)) :click! {:q {:css "#go"}})
        named (errors/with-ref composed "Login.submit")]
    (testing "shape: <op> <ref> (<resolved target>) — <said>; :ref in data; the rest untouched"
      (is (= (str "click! Login.submit ({:q {:css \"#go\"}}) — no such element: "
                  "Unable to locate element: {\"method\":\"css selector\",\"selector\":\"#nope\"}")
             (ex-message named)))
      (is (= "Login.submit" (:ref (ex-data named))))
      (is (= (ex-data composed) (dissoc (ex-data named) :ref)) ":raw, :type, :op, :target — as composed")
      (is (identical? (ex-cause composed) (ex-cause named)) "the driver's own exception stays the cause")
      (is (errors/boundary-error? named))
      (is (not (errors/driver-exception? named))))
    (testing "idempotent: a second application returns the same object, whatever the ref"
      (is (identical? named (errors/with-ref named "Login.submit")))
      (is (identical? named (errors/with-ref named "something else"))))
    (testing "non-boundary errors pass through as they are"
      (let [ours (ex-info "Expected element to be visible" {:type :browser/assertion-failed})
            raw  (slingshot (no-such-element-dump))]
        (is (identical? ours (errors/with-ref ours "Login.submit")))
        (is (identical? raw (errors/with-ref raw "Login.submit")) "an uncomposed driver throw is not this seam's to rewrite")
        (is (identical? composed (errors/with-ref composed nil)) "no ref, no change")))
    (testing "P1: the ref collapses by EDN equality — a typed locator is named once"
      (is (str/starts-with? (ex-message (errors/with-ref composed "{:css \"#go\"}"))
                            "click! {:css \"#go\"} — no such element"))
      (is (str/starts-with? (ex-message (errors/with-ref composed "{:css   \"#go\"}"))
                            "click! {:css   \"#go\"} — ")
          "EDN equality, not text: the author's spacing")
      (is (str/starts-with? (ex-message (errors/with-ref composed "{:q {:css \"#go\"}}"))
                            "click! {:q {:css \"#go\"}} — ")
          "the wrapper spelled out IS the target"))
    (testing "P1: a symbolic ref never collapses, however short, and never by substring"
      (let [short (errors/driver-failure (slingshot (no-such-element-dump)) :fill! {:q {:css "[name=q]"}})]
        (is (str/starts-with? (ex-message (errors/with-ref short "name"))
                              "fill! name ({:q {:css \"[name=q]\"}}) — ")))
      (is (str/starts-with? (ex-message (errors/with-ref composed "the Login button"))
                            "click! the Login button ({:q {:css \"#go\"}}) — "))
      (is (str/starts-with? (ex-message (errors/with-ref composed "{:css \"#other\"}"))
                            "click! {:css \"#other\"} ({:q {:css \"#go\"}}) — ")
          "a different EDN locator is not the target")
      (is (str/starts-with? (ex-message (errors/with-ref composed "#go"))
                            "click! #go ({:q {:css \"#go\"}}) — ")
          "a ref that does not read as EDN is shown beside the target"))
    (testing "P2: `said` is never truncated — a message without the composed prefix rides whole"
      (let [odd (ex-info "something the boundary did not compose" (ex-data composed))]
        (is (= "click! Login.submit ({:q {:css \"#go\"}}) — something the boundary did not compose"
               (ex-message (errors/with-ref odd "Login.submit"))))))
    (testing "the transport edge composes the same way"
      (let [http-ex (slingshot {:type :etaoin/http-ex :method :post :path "session/s/url"
                                :host "127.0.0.1" :port 1 :driver {:process "…"}})
            t (errors/with-ref (errors/driver-failure http-ex :open-to! "http://x/") "the app")]
        (is (= "open-to! the app (\"http://x/\") — driver transport error (POST session/s/url)" (ex-message t)))
        (is (= "the app" (:ref (ex-data t))))))))

(deftest transient-dom-error-structured-codes
  (testing "each transient W3C code (structured) is retryable"
    (doseq [code ["stale element reference" "no such element" "detached shadow root"]]
      (is (errors/transient-dom-error? (http-error code))
          (str code " should be a transient DOM error"))
      (is (= code (errors/webdriver-error-code (http-error code)))
          "code is extracted from [:response :value :error]"))))

(deftest transient-dom-error-legacy-message-surfaces
  (testing "legacy message-only surfaces stay retryable (no clean W3C code)"
    (is (errors/transient-dom-error?
         (ex-info "stale element: handle is stale" {}))
        "older 'stale element' message path")
    (is (errors/transient-dom-error?
         (ex-info "org.openqa...StaleElementReferenceException: x" {}))
        "Java StaleElementReferenceException message")
    (is (errors/transient-dom-error?
         (ex-info "no such element: Unable to locate" {}))
        "'no such element' message path"))

  (testing "the sl-bnk chromedriver inspector error stays covered"
    ;; DevTools inspector message — NO W3C code; message is the only signal.
    (is (errors/transient-dom-error?
         (ex-info "Node with given id does not belong to the document" {}))
        "sl-bnk navigation-race case must remain retryable")))

(deftest non-transient-errors-are-not-retryable
  (testing "EXCLUDED W3C codes are NOT treated as transient (over-match guard)"
    (doseq [code ["element click intercepted" "element not interactable"
                  "invalid element state" "move target out of bounds"]]
      (is (not (errors/transient-dom-error? (http-error code)))
          (str code " must NOT auto-retry — it usually signals a real bug"))))

  (testing "session-death and arbitrary errors are not transient DOM errors"
    (is (not (errors/transient-dom-error? (http-error "invalid session id"))))
    (is (not (errors/transient-dom-error? (ex-info "boom" {}))))
    (is (not (errors/transient-dom-error? (ex-info "assertion failed: 1 != 2" {}))))))

(deftest webdriver-error-code-extraction
  (testing "returns nil when there is no structured WebDriver response"
    (is (nil? (errors/webdriver-error-code (ex-info "plain" {}))))
    (is (nil? (errors/webdriver-error-code (ex-info "x" {:type :other}))))))

;; -----------------------------------------------------------------------------
;; Error class (sl-kowi): the transport's no-answer edge
;; -----------------------------------------------------------------------------

(defn- http-ex
  "A synthetic etaoin :etaoin/http-ex — the request itself THREW (etaoin
   1.1.42 etaoin.impl.client/call), matching the real ex-data shape AND the
   real message: etaoin throws through slingshot, whose message is the whole
   ex-data pretty-printed (`throw+: {…}`) — the dump itself (sl-6qf6 F1)."
  []
  (let [data {:type :etaoin/http-ex :host "127.0.0.1" :port 9515
              :method :post :path "session/abc/url"
              :driver {:type :chrome :host "127.0.0.1" :port 9515 :session "abc"}
              :payload {:url "http://127.0.0.1:59999/"}}]
    (ex-info (str "throw+: " (pr-str data))
             data
             (java.net.ConnectException. "Connection refused"))))

(deftest observation-error-is-the-http-ex-edge-only
  (testing ":etaoin/http-ex (no response existed) is the observation edge"
    (is (errors/observation-error? (http-ex))))
  (testing ":etaoin/http-error is an ANSWER from the driver — never classified here"
    (doseq [code ["no such element" "invalid session id" "unknown error"]]
      (is (not (errors/observation-error? (http-error code))) code)))
  (testing "arbitrary throws are not"
    (is (not (errors/observation-error? (ex-info "boom" {}))))))

(deftest classify-observation-labels-only-the-edge
  (testing "an http-ex is rethrown with :error/class :observation, its OWN message and the
            allowlisted ex-data (sl-6qf6 — the driver's answer, not a driver dump), cause chained"
    (let [thrown (try (errors/classify-observation #(throw (http-ex)))
                      nil
                      (catch clojure.lang.ExceptionInfo e e))]
      (is (= :observation (:error/class (ex-data thrown))))
      (is (= :etaoin/http-ex (:type (ex-data thrown))))
      (is (= 9515 (:port (ex-data thrown))) "the allowlisted keys survive the projection")
      (is (= "Driver unreachable: POST session/abc/url to 127.0.0.1:9515 threw — Connection refused"
             (ex-message thrown))
          "the message is composed here — etaoin's slingshot message IS the dump (F1)")
      (is (= :etaoin/http-ex (:type (ex-data (ex-cause thrown)))) "original is the cause")))
  (testing "every other throw passes through as the SAME object"
    (let [original (http-error "no such element")
          thrown (try (errors/classify-observation #(throw original))
                      nil
                      (catch clojure.lang.ExceptionInfo e e))]
      (is (identical? original thrown)))
    (is (thrown? ArithmeticException (errors/classify-observation #(/ 1 0)))))
  (testing "a non-throwing f returns its value"
    (is (= 42 (errors/classify-observation (constantly 42))))))

;; -----------------------------------------------------------------------------
;; The SUT-unreachable navigation edge (sl-kowi rider)
;; -----------------------------------------------------------------------------

(defn- navigation-error
  "The REAL shape observed live (Chrome/ChromeDriver 151, 08-30): the
   navigate command fails with :etaoin/http-error 500, W3C `unknown
   error`, the net code in the message."
  [net-code]
  (ex-info "throw+: {...}"
           {:type :etaoin/http-error
            :status 500
            :method :post
            :path "session/abc/url"
            :response {:value {:error "unknown error"
                               :message (str "unknown error: net::" net-code
                                             "\n  (Session info: chrome=151.0.7922.174)")}}}))

(defn- navigation-timeout-error
  "The REAL shape from the 09-03 audit probe (Chrome 152 / ChromeDriver
   151, page-load timeout 3s, a server that accepts and never writes): the
   navigate command fails with :etaoin/http-error 500, W3C `timeout`."
  []
  (ex-info "throw+: {...}"
           {:type :etaoin/http-error
            :status 500
            :method :post
            :path "session/abc/url"
            :response {:value {:error "timeout"
                               :message (str "timeout: Timed out receiving message"
                                             " from renderer: 3.000\n  (Session info:"
                                             " chrome=152.0.7977.75)")}}}))

(deftest navigation-timeout-is-the-w3c-timeout-answer
  ;; sl-od2v (Warden W4): the silent-SUT hard line — kowi Ruling 3c.
  (is (errors/navigation-timeout? (navigation-timeout-error)))
  (testing "a net-code answer, the transport edge, a plain driver answer and a
            non-etaoin throw are not it"
    (is (not (errors/navigation-timeout? (navigation-error "ERR_CONNECTION_REFUSED"))))
    (is (not (errors/navigation-timeout? (http-ex))))
    (is (not (errors/navigation-timeout? (http-error "no such element"))))
    (is (not (errors/navigation-timeout? (ex-info "boom" {}))))))

(deftest classify-navigation-labels-the-silent-sut
  (testing "a page-load timeout at the navigation → SUT silent, :observation,
            :w3c-error + :url aboard, cause chained — was unclassified, exit 1"
    (let [thrown (try (errors/classify-navigation
                       #(throw (navigation-timeout-error))
                       "http://127.0.0.1:59998/")
                      nil
                      (catch clojure.lang.ExceptionInfo e e))
          data (ex-data thrown)]
      (is (= "SUT silent: navigation timed out for http://127.0.0.1:59998/"
             (ex-message thrown)))
      (is (= :observation (:error/class data)))
      (is (= "timeout" (:w3c-error data)))
      (is (= "http://127.0.0.1:59998/" (:url data)))
      (is (= :etaoin/http-error (:type data)) "original ex-data merged")
      (is (= "timeout" (get-in (ex-data (ex-cause thrown)) [:response :value :error]))
          "original is the cause"))))

(deftest unreachable-net-error-is-the-closed-set
  (testing "each code in the closed set is extracted from the W3C message"
    (doseq [code errors/unreachable-net-errors]
      (is (= code (errors/unreachable-net-error (navigation-error code))) code)))
  (testing "sl-od2v: the generic timeout and the empty response are in the set"
    (is (contains? errors/unreachable-net-errors "ERR_TIMED_OUT"))
    (is (contains? errors/unreachable-net-errors "ERR_EMPTY_RESPONSE")))
  (testing "request errors and everything else stay nil"
    (doseq [code ["ERR_UNSAFE_PORT" "ERR_INVALID_URL" "ERR_ABORTED" "ERR_SOMETHING_NEW"]]
      (is (nil? (errors/unreachable-net-error (navigation-error code))) code))
    (is (nil? (errors/unreachable-net-error (http-error "no such element"))))
    (is (nil? (errors/unreachable-net-error (http-ex)))
        "the transport edge is classify-observation's, not this one")
    (is (nil? (errors/unreachable-net-error (ex-info "boom" {}))))))

(deftest classify-navigation-labels-only-the-unreachable-edge
  (testing "a refused navigation → SUT unreachable, :observation, url + code aboard, cause chained"
    (let [thrown (try (errors/classify-navigation
                       #(throw (navigation-error "ERR_CONNECTION_REFUSED"))
                       "http://localhost:59999/nope")
                      nil
                      (catch clojure.lang.ExceptionInfo e e))
          data (ex-data thrown)]
      (is (= "SUT unreachable: ERR_CONNECTION_REFUSED for http://localhost:59999/nope"
             (ex-message thrown)))
      (is (= :observation (:error/class data)))
      (is (= "ERR_CONNECTION_REFUSED" (:net-error data)))
      (is (= "http://localhost:59999/nope" (:url data)))
      (is (= :etaoin/http-error (:type data)) "original ex-data merged")
      (is (= 500 (:status (ex-data (ex-cause thrown)))) "original is the cause")))
  (testing "an unsafe-port navigation and a plain driver answer pass through as the SAME object"
    (doseq [original [(navigation-error "ERR_UNSAFE_PORT") (http-error "no such element")]]
      (is (identical? original
                      (try (errors/classify-navigation #(throw original) "http://x/")
                           nil
                           (catch clojure.lang.ExceptionInfo e e))))))
  (testing "the transport's own http-ex passes through untouched (the outer wrapper labels it)"
    (let [original (http-ex)]
      (is (identical? original
                      (try (errors/classify-navigation #(throw original) "http://x/")
                           nil
                           (catch clojure.lang.ExceptionInfo e e))))))
  (testing "a successful navigation returns f's value"
    (is (= :navigated (errors/classify-navigation (constantly :navigated) "http://x/")))))

;; -----------------------------------------------------------------------------
;; The driver's answer, not a driver dump (sl-6qf6)
;; -----------------------------------------------------------------------------

(defn- read-fixture
  "A live-captured etaoin ex-data (test/fixtures/browser/*.edn). The
   placeholders (<DRIVER-PORT> etc.) are not readable EDN — swap them for
   representative values first, so the shape is the real one, keys and all."
  [name]
  (-> (slurp (str "test/fixtures/browser/" name ".edn"))
      (str/replace "<DRIVER-PORT>" "50343")
      (str/replace "<EPOCH-MS>" "1789961645559")
      (str/replace #"<[A-Z-]+>" "placeholder")
      edn/read-string))

(def ^:private refused-ex-data (read-fixture "refused-navigation-ex-data"))

(def ^:private transport-capture
  "The transport fixture carries the real MESSAGE beside the ex-data (F1)."
  (read-fixture "transport-http-ex-data"))
(def ^:private http-ex-data (:ex-data transport-capture))

(defn- real-http-ex
  "The captured transport throw rebuilt whole: slingshot's message, the
   ex-data, and the cause it had live (a ConnectException)."
  []
  (ex-info (:ex-message transport-capture)
           http-ex-data
           (java.net.ConnectException. (:cause-message transport-capture))))

(deftest fixtures-are-the-real-dump
  (testing "the captured shapes carry the dump the bead names — the guard is not blind"
    (is (some? (get-in refused-ex-data [:driver :process])))
    (is (string? (get-in refused-ex-data [:response :value :stacktrace])))
    (is (contains? refused-ex-data :payload))
    (is (some? (:driver http-ex-data)))
    (is (contains? http-ex-data :payload)))
  (testing "the real transport MESSAGE is the dump (slingshot pretty-prints the ex-data)"
    (is (str/starts-with? (:ex-message transport-capture) "throw+: {"))
    (is (str/includes? (:ex-message transport-capture) ":driver"))
    (is (str/includes? (:ex-message transport-capture) ":payload"))))

(deftest sanitize-driver-ex-data-is-an-allowlist
  (testing "the refused navigation answer: what was asked, of which driver, and what it answered"
    (is (= {:type :etaoin/http-error
            :status 500
            :method :post
            :path "session/placeholder/url"
            :host "127.0.0.1"
            :port 50343
            :response {:value {:error "unknown error"
                               :message (str "unknown error: net::ERR_CONNECTION_REFUSED"
                                             "\n  (Session info: chrome=153.0.8010.52)")}}}
           (errors/sanitize-driver-ex-data refused-ex-data)))
    (let [before (count (pr-str refused-ex-data))
          after (count (pr-str (errors/sanitize-driver-ex-data refused-ex-data)))]
      (is (< after 300) (str "sanitized record is small: " after " bytes"))
      (is (> before (* 4 after)) (str "dump " before " → record " after))))
  (testing "the transport edge: no answer existed, so no :response — and no :driver, no :payload"
    (is (= {:type :etaoin/http-ex :method :post :path "session/no-session/url"
            :host "127.0.0.1" :port 50343}
           (errors/sanitize-driver-ex-data http-ex-data))))
  (testing "dropped by omission, never by name"
    (doseq [data [refused-ex-data http-ex-data]
            k [:driver :payload :webdriver-url :process-liveness-ex :anything-a-future-etaoin-adds]]
      (is (not (contains? (errors/sanitize-driver-ex-data (assoc data :anything-a-future-etaoin-adds 1)) k))
          (str k))))
  (testing "total: a non-etaoin ex-data projects to what it has of the allowlist"
    (is (= {} (errors/sanitize-driver-ex-data {:foo 1})))
    (is (= {:type :bindings/capture-failure} (errors/sanitize-driver-ex-data {:type :bindings/capture-failure :locator "x"})))))

(deftest classified-navigation-carries-the-answer-not-the-dump
  (testing "the refused arm, on the REAL captured shape: sanitized record + classification keys, cause preserved"
    (let [original (ex-info "throw+: {...}" refused-ex-data)
          thrown (try (errors/classify-navigation #(throw original) "http://127.0.0.1:59999/")
                      nil
                      (catch clojure.lang.ExceptionInfo e e))
          data (ex-data thrown)]
      (is (= "SUT unreachable: ERR_CONNECTION_REFUSED for http://127.0.0.1:59999/" (ex-message thrown)))
      (is (= (assoc (errors/sanitize-driver-ex-data refused-ex-data)
                    :error/class :observation
                    :net-error "ERR_CONNECTION_REFUSED"
                    :url "http://127.0.0.1:59999/")
             data))
      (is (not (contains? data :driver)))
      (is (nil? (get-in data [:response :value :stacktrace])))
      (is (identical? original (ex-cause thrown)) "the full dump is one ex-cause away")
      (is (some? (get-in (ex-data (ex-cause thrown)) [:driver :process])))))
  (testing "the timeout arm, on the same real shape with the driver's timeout answer swapped in"
    (let [timeout-data (assoc-in refused-ex-data [:response :value]
                                 {:error "timeout"
                                  :message "timeout: Timed out receiving message from renderer: 3.000\n  (Session info: chrome=153.0.8010.52)"
                                  :stacktrace (get-in refused-ex-data [:response :value :stacktrace])})
          thrown (try (errors/classify-navigation #(throw (ex-info "throw+: {...}" timeout-data)) "http://127.0.0.1:59998/")
                      nil
                      (catch clojure.lang.ExceptionInfo e e))
          data (ex-data thrown)]
      (is (= "timeout" (:w3c-error data)))
      (is (= :observation (:error/class data)))
      (is (not (contains? data :driver)))
      (is (= #{:error :message} (set (keys (get-in data [:response :value]))))))))

(deftest classified-observation-carries-the-answer-not-the-dump
  (testing "the transport edge, on the REAL captured http-ex shape — data AND message"
    (let [original (real-http-ex)
          thrown (try (errors/classify-observation #(throw original))
                      nil
                      (catch clojure.lang.ExceptionInfo e e))
          data (ex-data thrown)
          msg (ex-message thrown)]
      (is (= (assoc (errors/sanitize-driver-ex-data http-ex-data) :error/class :observation) data))
      (is (not (contains? data :driver)))
      (is (not (contains? data :payload)))
      (is (= "Driver unreachable: POST session/no-session/url to 127.0.0.1:50343 threw — Connection refused" msg))
      (is (not (str/includes? msg ":driver")) "the message carries no driver map")
      (is (not (str/includes? msg ":payload")) "the message carries no payload")
      (is (< (count msg) (count (:ex-message transport-capture))))
      (is (identical? original (ex-cause thrown)) "the full dump, message included, is the cause")))
  (testing "transport-edge-message is total: no cause, no method — still no dump"
    (is (= "Driver unreachable: (request) to 127.0.0.1:1 threw"
           (errors/transport-edge-message (ex-info "throw+: {…}" {:type :etaoin/http-ex :host "127.0.0.1" :port 1 :driver {:x 1}}))))))

;; -----------------------------------------------------------------------------
;; A stale member (sl-g42r)
;; -----------------------------------------------------------------------------

(deftest stale-member-error-is-the-named-type-and-the-w3c-answer
  (let [ours (errors/stale-member :get-text {:el :h})
        w3c (errors/driver-failure (slingshot (assoc-in (no-such-element-dump) [:response :value :error] "stale element reference"))
                                   :get-text {:el :h})
        absent (errors/driver-failure (slingshot (no-such-element-dump)) :click! {:id "nope"})]
    (testing "true for the Playwright adapter's own error and for WebDriver's answer"
      (is (errors/stale-member-error? ours))
      (is (errors/stale-member-error? w3c)))
    (testing "false for an element that was never found, and for anything else"
      (is (not (errors/stale-member-error? absent)))
      (is (not (errors/stale-member-error? (ex-info "boom" {:type :boom}))))
      (is (not (errors/stale-member-error? (RuntimeException. "stale element")))
          "by type or W3C code, never by a word in a message"))
    (testing "a verify step retries on it: DOM in flux, like WebDriver's"
      (is (errors/transient-dom-error? ours)))
    (testing "it is not an absence: a poll that ends on it is not stamped an assertion verdict"
      (is (not (errors/absent-element-error? ours))))))

(deftest stale-member-is-in-boundary-form
  (let [e (errors/stale-member :click! {:el :h})
        d (ex-data e)]
    (is (= :browser/stale-member (:type d)))
    (is (= "click! {:el :h} — stale member: its node has left the page since it was found" (ex-message e)))
    (is (errors/boundary-error? e) "at-boundary passes it through; with-ref can name the reference")
    (is (identical? e (try (errors/at-boundary :click! {:el :h} #(throw e)) (catch Exception x x))))
    (is (= "click! Feed.post[2] ({:el :h}) — stale member: its node has left the page since it was found"
           (ex-message (errors/with-ref e "Feed.post[2]"))))
    (testing "the driver's own exception, when one prompted it, rides as cause and :raw"
      (let [cause (RuntimeException. "Element is not attached to the DOM")
            e2 (errors/stale-member :click! {:el :h} cause)]
        (is (= cause (ex-cause e2)))
        (is (= "Element is not attached to the DOM" (get-in (ex-data e2) [:raw :message])))))))

(deftest no-such-element-is-the-strict-absence-reading
  ;; sl-59jn: the observer's reading — the driver's "no such element" only;
  ;; absent-element-error? (the step-poll reading) still adds the PW timeout
  (let [pw-timeout (ex-info "visible? — TimeoutError: Timeout 30000ms exceeded."
                            {:type :playwright/error :class "com.microsoft.playwright.TimeoutError" :boundary true})
        pw-other (ex-info "click! — PlaywrightException: boom"
                          {:type :playwright/error :class "com.microsoft.playwright.PlaywrightException" :boundary true})
        etaoin-absent (ex-info "no such element" {:type :etaoin/http-error :response {:value {:error "no such element"}}})
        pw-absent (ex-info "no such element" {:type :browser/no-such-element :response {:value {:error "no such element"}}})
        stale (ex-info "stale" {:type :etaoin/http-error :response {:value {:error "stale element reference"}}})]
    (is (errors/no-such-element-error? etaoin-absent))
    (is (errors/no-such-element-error? pw-absent))
    (is (not (errors/no-such-element-error? pw-timeout)) "a timeout is not an answer")
    (is (not (errors/no-such-element-error? pw-other)))
    (is (not (errors/no-such-element-error? stale)))
    (is (errors/absent-element-error? pw-timeout) "the step-poll reading is unchanged")))

;; -----------------------------------------------------------------------------
;; sl-gcuz: one transport-death predicate, both backends
;; -----------------------------------------------------------------------------

(defn- pw-composed
  "A Playwright exception as the adapter boundary composes it."
  [_ msg op target]
  (errors/driver-failure (com.microsoft.playwright.PlaywrightException. ^String msg)
                         op target))

(deftest a-playwright-connection-that-dies-is-the-transport-edge
  (doseq [said ["Target page, context or browser has been closed"
                "Browser has been closed" "Target closed" "Connection closed"
                "Playwright connection closed"
                ;; sl-rowy: the driver process killed mid-look, measured live
                ;; (sl-qozj) — the pinned client's words, verbatim
                "Failed to read message from driver, pipe closed."]]
    (testing said
      (let [e (pw-composed nil (str said "\nCall log:\n  - waiting for locator") :get-text {:css "#x"})]
        (is (errors/observation-error? e))
        (testing "a step's look: classified :observation (unobserved), the message names the edge"
          (let [thrown (try (errors/classify-observation #(throw e)) nil
                            (catch clojure.lang.ExceptionInfo x x))]
            (is (= :observation (:error/class (ex-data thrown))))
            (is (re-find #"^Driver unreachable: get-text — the Playwright connection closed: " (ex-message thrown)))
            (is (not (re-find #"Call log" (ex-message thrown))) "first line only"))))))
  (testing "a Playwright answer is not the edge"
    (doseq [said ["Timeout 30000ms exceeded." "strict mode violation: locator resolved to 2 elements"
                  "Element is not attached to the DOM"
                  ;; sl-rowy: the client's driver TIMEOUT (a TimeoutError):
                  ;; reached and slow, an answer, not the edge
                  "Timeout 30000ms exceeded while waiting for the driver to respond to Frame.queryCount. The driver is not responding."]]
      (is (not (errors/observation-error? (pw-composed nil said :click! {:css "#x"}))) said)))
  (testing "a closed window is an answer (the adapter's own :browser/window-closed)"
    (is (not (errors/observation-error? (errors/window-closed :click! {:css "#x"}))))))

(deftest a-playwright-navigation-timeout-is-sut-silent
  ;; The navigation classifier's timeout arm was WebDriver-only.
  (let [timeout (errors/driver-failure
                 (com.microsoft.playwright.TimeoutError. "Timeout 3000ms exceeded.\n=========================== logs")
                 :open-to! "http://127.0.0.1:1/x")
        thrown (try (errors/classify-navigation #(throw timeout) "http://127.0.0.1:1/x") nil
                    (catch clojure.lang.ExceptionInfo x x))]
    (is (= :observation (:error/class (ex-data thrown))))
    (is (= "SUT silent: navigation timed out for http://127.0.0.1:1/x" (ex-message thrown)))))
