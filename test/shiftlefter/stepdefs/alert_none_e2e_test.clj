(ns shiftlefter.stepdefs.alert-none-e2e-test
  "sl-dopi (Warden 0.5.8), live on both backends: `accepts the alert` and
   `dismisses the alert` with NO alert open fail at once with the driver's
   own `no such alert` — on Playwright they used to pass having answered
   nothing. On the fixture `:timers` page, nothing clicked, so no alert is
   ever raised. Gated like every live test."
  (:require [clojure.test :refer [deftest is testing use-fixtures]]
            [shiftlefter.browser.errors :as errors]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.capabilities.ctx :as cap]
            [shiftlefter.demo.fixture.timers]
            [shiftlefter.examples.e2e-helpers :as h]
            [shiftlefter.stepengine.bind :as bind]
            [shiftlefter.stepengine.bindings :as bindings]
            [shiftlefter.stepengine.registry :as registry]
            [shiftlefter.stepdefs.browser]))

(use-fixtures :once
  (fn [f]
    (registry/clear-registry!)
    (require 'shiftlefter.stepdefs.browser :reload)
    (f)))

(defn- invoke-step [text ctx]
  (let [stepdef (first (filter #(re-matches (:pattern %) text) (registry/all-stepdefs)))
        _ (when-not stepdef (throw (ex-info (str "no stepdef binds: " text) {})))
        matcher (doto (re-matcher (:pattern stepdef) text) (.matches))
        raw (mapv #(.group matcher %) (range 1 (inc (.groupCount matcher))))
        kinds (bind/default-slot-kinds (:metadata stepdef) (count raw))
        captures (:ok (bindings/normalize-captures raw kinds ctx))
        args (if (= (:arity stepdef) (inc (count captures))) (into [ctx] captures) captures)]
    (apply (:fn stepdef) args)))

(defn- check [{:keys [browser]}]
  (let [ctx (cap/assoc-capability {} :web browser :ephemeral :alice)]
    (doseq [text [":alice accepts the alert" ":alice dismisses the alert"]]
      (testing text
        (let [t0 (System/nanoTime)
              e (try (invoke-step text ctx) nil (catch Exception e e))
              ms (/ (- (System/nanoTime) t0) 1e6)]
          (is (some? e) "fails: there is no alert to answer")
          (is (= "no such alert" (some-> e errors/webdriver-error-code)) (some-> e ex-message))
          (is (< ms 2000) (str "at once, not after a wait (" ms " ms)")))))))

;; errata sl-dopi — which window's alert a step sees. An alert raised in a
;; second window while the scenario is back on the first: Playwright hears
;; dialogs per browser CONTEXT (sl-zpau chose that, so a second window's
;; alert is never auto-dismissed for want of a listener) and sees it;
;; WebDriver's user prompts belong to their own window, and the first
;; window has none.

(defn- check-other-windows-alert [{:keys [browser]} adapter]
  (let [ctx (cap/assoc-capability {} :web browser :ephemeral :alice)]
    (invoke-step ":alice clicks {:id \"open-popup\"}" ctx)
    ;; A window a click opens is not always listed the instant the click
    ;; returns (windows_frames_e2e's windows-settled): wait for two.
    (let [deadline (+ (System/currentTimeMillis) 3000)]
      (loop []
        (when (and (< (count (bp/list-windows browser)) 2) (< (System/currentTimeMillis) deadline))
          (Thread/sleep 100)
          (recur))))
    (invoke-step ":alice switches to the next window" ctx)
    (invoke-step ":alice should see {:id \"heading\"} with text 'Popup 1'" ctx)
    (invoke-step ":alice clicks {:id \"alert-later\"}" ctx)
    (invoke-step ":alice switches to the next window" ctx)
    (invoke-step ":alice should see {:id \"heading\"} with text 'Timers'" ctx)
    (let [t0 (System/nanoTime)
          seen (try (binding [shiftlefter.stepdefs.browser/*retry-timeout-ms* 1500]
                      (invoke-step ":alice should see an alert with 'From the popup'" ctx))
                    :seen
                    (catch Exception e (ex-message e)))
          ms (long (/ (- (System/nanoTime) t0) 1e6))]
      (println (str "[sl-dopi] " (name adapter) ": the popup's alert, from the first window → "
                    (pr-str seen) " after " ms " ms"))
      (case adapter
        :playwright (is (= :seen seen) "heard context-wide")
        ;; Measured 2026-11-20 (Chrome 158 / ChromeDriver 158): ChromeDriver
        ;; does not answer "no alert" here — Get Alert Text hangs while the
        ;; other window holds its prompt, until the transport timeout. The
        ;; step's deadline does not bound it (sl-gwe5).
        :etaoin (is (re-find #"(?i)driver unreachable.*alert/text.*timed out" (str seen))
                    (str "the driver's request timed out on Get Alert Text: " (pr-str seen)))))))

(def ^:private measure-cross-window?
  "The WebDriver half of the cross-window pin is a MEASUREMENT, opt-in
   (Tower, 2026-11-20): ChromeDriver's Get Alert Text hangs about 60 s
   there (sl-gwe5) and the session leaves a 150 MB profile behind
   (sl-vx92), so it cannot sit in the routine live suite whose
   scoped_dir count catches leaks. The gate comes off when sl-vx92 is
   fixed."
  (= "1" (System/getenv "SHIFTLEFTER_MEASURE_CROSS_WINDOW_ALERT")))

(deftest ^:e2e another-windows-alert-etaoin
  (if-not (and h/live? measure-cross-window?)
    (is true "skipped — a measurement: needs SHIFTLEFTER_LIVE_WEBDRIVER and SHIFTLEFTER_MEASURE_CROSS_WINDOW_ALERT=1")
    (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [:timers] :path "/timers"}
                    #(check-other-windows-alert % :etaoin))))

(deftest ^:e2e another-windows-alert-playwright
  (if-not h/live-playwright?
    (is true "skipped — SHIFTLEFTER_LIVE_PLAYWRIGHT not set")
    (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [:timers] :path "/timers" :adapter :playwright}
                    #(check-other-windows-alert % :playwright))))

(deftest ^:e2e no-alert-to-answer-etaoin
  (if-not h/live?
    (is true "skipped — SHIFTLEFTER_LIVE_WEBDRIVER not set")
    (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [:timers] :path "/timers"} check)))

(deftest ^:e2e no-alert-to-answer-playwright
  (if-not h/live-playwright?
    (is true "skipped — SHIFTLEFTER_LIVE_PLAYWRIGHT not set")
    (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [:timers] :path "/timers" :adapter :playwright} check)))
