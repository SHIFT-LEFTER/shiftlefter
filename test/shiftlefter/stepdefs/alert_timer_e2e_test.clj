(ns shiftlefter.stepdefs.alert-timer-e2e-test
  "The live pair for sl-fgh0 on the fixture `:timers` page: an alert the
   page raises from a timer, after the click returned, is seen by
   `should see an alert` issued the instant the click returns, on
   both backends (on Playwright only because each dialog read now pumps
   the driver's pending events). And, with that alert still OPEN,
   `should be on` and the Playwright console drain answer within the
   ordinary poll budget — they must not hang on a page whose script world
   a dialog has frozen (the reason the pump is a context cookie read and
   not a title read). Beside the open alert both backends now answer as
   WebDriver does by Chrome's default (sl-hlvv, the Chair's option B): the
   step dismisses the alert and fails `unexpected alert open`, naming its
   text. Also Warden's reproduction (a read the alert arrives under) and
   Tower's C1 measure (leaving a page that asks first). Drives the real
   stepdefs over a real browser; gated like every live test."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing use-fixtures]]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.capabilities.ctx :as cap]
            [shiftlefter.demo.fixture.timers]
            [shiftlefter.examples.e2e-helpers :as h]
            [shiftlefter.stepengine.bind :as bind]
            [shiftlefter.stepengine.bindings :as bindings]
            [shiftlefter.stepengine.registry :as registry]
            [shiftlefter.webdriver.playwright.browser :as pw]))

(use-fixtures :once
  (fn [f]
    (registry/clear-registry!)
    (require 'shiftlefter.stepdefs.browser :reload)
    (f)))

(defn- find-stepdef [text]
  (first (filter #(re-matches (:pattern %) text) (registry/all-stepdefs))))

(defn- invoke-step
  "Invoke the stepdef `text` binds with the engine's capture normalization
   (browser_test's helper, repeated)."
  [text ctx]
  (let [stepdef (find-stepdef text)
        _ (when-not stepdef (throw (ex-info (str "no stepdef binds: " text) {})))
        matcher (re-matcher (:pattern stepdef) text)
        _ (.matches matcher)
        raw (mapv #(.group matcher %) (range 1 (inc (.groupCount matcher))))
        kinds (bind/default-slot-kinds (:metadata stepdef) (count raw))
        normalized (bindings/normalize-captures raw kinds ctx)
        _ (when-let [err (:error normalized)] (throw (ex-info (:message err) err)))
        captures (:ok normalized)
        args (if (= (:arity stepdef) (inc (count captures)))
               (into [ctx] captures)
               captures)]
    (apply (:fn stepdef) args)))

(defn- timed
  "Run `f`; return [outcome elapsed-ms] where outcome is :ok or the
   exception's message."
  [f]
  (let [t0 (System/nanoTime)
        outcome (try (f) :ok (catch Throwable t (or (ex-message t) (str (class t)))))]
    [outcome (/ (- (System/nanoTime) t0) 1e6)]))

(def ^:private heading {:q {:css "#heading"}})

(defn- check-alert-from-a-timer [{:keys [browser base-url]} adapter]
  (let [ctx (-> (cap/assoc-capability {} :web browser :ephemeral :alice)
                (cap/assoc-run-interfaces
                 {:web {:type :web :adapter adapter :config {:base-url base-url}}}))]
    (is (= "Timers" (bp/get-text browser heading)))
    (bp/click! browser {:q {:css "#alert-later"}})
    (testing "issued at once, `should see an alert` waits for the timer's alert"
      ;; The bare form polls on both backends (WebDriver says no-alert by
      ;; throwing, Playwright by answering nil; the step reads both as
      ;; not-yet); the text form then reads the open alert.
      (let [[outcome ms] (timed #(invoke-step ":alice should see an alert" ctx))]
        (is (= :ok outcome))
        (is (< 100.0 ms) "the alert was not there when the click returned")
        (is (< ms 3000.0) "and it was seen well inside the budget"))
      (is (map? (invoke-step ":alice should see an alert with 'Later!'" ctx))))
    (when (= :playwright adapter)
      (testing "with the alert OPEN, the console drain answers at once (Playwright)"
        (let [[outcome ms] (timed #(pw/drain-console! browser))]
          (is (= :ok outcome))
          (is (< ms 1000.0) (str "the drain took " ms " ms beside an open alert")))))
    (testing "with the alert OPEN, `should be on` dismisses it and fails at once, on both backends (sl-hlvv)"
      ;; WebDriver's own reading (Chrome's default, dismiss and notify),
      ;; measured on sl-qozj item 5; Playwright now does the same (the
      ;; Chair's option B) — before, it read the address beside the alert.
      (let [[outcome ms] (timed #(invoke-step ":alice should be on '/timers'" ctx))]
        (is (< ms 4000.0) (str "answered in " ms " ms (" outcome ")"))
        (is (string? outcome) "the step failed")
        (is (str/includes? (str outcome) "unexpected alert open") (str outcome))
        (is (str/includes? (str outcome) "Later!") "the report names the alert's text")
        (println (str "[sl-hlvv] " (name adapter) ": should be on beside an open alert → "
                      outcome " in " (long ms) " ms"))))
    (testing "the alert was dismissed: none is left to accept, and the page ran past it"
      (let [[outcome _] (timed #(invoke-step ":alice accepts the alert" ctx))]
        (is (str/includes? (str outcome) "no such alert") (str outcome)))
      (is (map? (invoke-step ":alice should see {:id \"status\"} with text 'alerted'" ctx))
          "the page ran past the alert"))))

(defn- check-a-read-the-alert-arrives-under
  "Warden's reproduction (sl-hlvv, A05): the alert opens while nothing talks
   to the driver, so the next call is the first to hear it. On Playwright
   `Locator.count` and `Page.title` take no timeout, and they hung for good
   (48 s, until the alert was accepted by hand). Each read must now fail at
   once, `unexpected alert open`, and leave the page usable. No call here
   runs on another thread, and none is left running (Tower's C2)."
  [{:keys [browser]} adapter]
  (doseq [[label read] [["element-count" #(bp/element-count browser heading)]
                        ["get-title" #(bp/get-title browser)]]]
    (testing label
      (bp/click! browser {:q {:css "#alert-later"}})
      (Thread/sleep 700) ; the timer's alert (400 ms) is open, unheard
      (let [[outcome ms] (timed read)]
        (is (str/includes? (str outcome) "unexpected alert open") (str outcome))
        (is (str/includes? (str outcome) "Later!") (str outcome))
        (is (< ms 1000.0) (str "answered in " ms " ms"))
        (println (str "[sl-hlvv] " (name adapter) ": " label " under an alert → " outcome " in " (long ms) " ms")))
      (is (= "alerted" (bp/get-text browser {:q {:css "#status"}})) "the page ran past the alert"))))

(defn- check-leaving-a-page-that-asks-first
  "Tower's C1 on sl-hlvv: a `beforeunload` dialog is heard by the same
   listener. Leaving a page that asks first (the click arms the handler and
   is the user activation Chrome needs to show the dialog) leaves it, on
   both backends: ChromeDriver accepts the dialog itself (measured, run 1b:
   51 ms), and Playwright's listener now accepts it at once — held, it
   blocked the navigation to Playwright's own 30 s timeout and the scenario
   stayed on the old page. The navigation is the LAST page call here
   (Tower's C2): if it blocks, it ends at the driver's own timeout."
  [{:keys [browser base-url]} adapter]
  (bp/click! browser {:q {:css "#guard-leave"}})
  (is (= "guarded" (bp/get-text browser {:q {:css "#status"}})))
  (let [[outcome ms] (timed #(bp/open-to! browser (str base-url "/timers/popup/1")))]
    (println (str "[sl-hlvv C1] " (name adapter) ": open-to! away from a beforeunload page → " outcome " in " (long ms) " ms"))
    (is (= :ok outcome) (str outcome))
    (is (< ms 5000.0) (str "left in " ms " ms"))
    (is (str/ends-with? (bp/get-url browser) "/timers/popup/1") "the page was left")))

(deftest ^:e2e alert-from-a-timer-etaoin
  (if-not h/live?
    (is true "skipped — SHIFTLEFTER_LIVE_WEBDRIVER not set")
    (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [:timers] :path "/timers"}
                    (fn [world] (check-alert-from-a-timer world :etaoin)))))

(deftest ^:e2e alert-from-a-timer-playwright
  (if-not h/live-playwright?
    (is true "skipped — SHIFTLEFTER_LIVE_PLAYWRIGHT not set")
    (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [:timers] :path "/timers" :adapter :playwright}
                    (fn [world] (check-alert-from-a-timer world :playwright)))))

(deftest ^:e2e a-read-under-an-unheard-alert-etaoin
  (if-not h/live?
    (is true "skipped — SHIFTLEFTER_LIVE_WEBDRIVER not set")
    (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [:timers] :path "/timers"}
                    (fn [world] (check-a-read-the-alert-arrives-under world :etaoin)))))

(deftest ^:e2e a-read-under-an-unheard-alert-playwright
  (if-not h/live-playwright?
    (is true "skipped — SHIFTLEFTER_LIVE_PLAYWRIGHT not set")
    (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [:timers] :path "/timers" :adapter :playwright}
                    (fn [world] (check-a-read-the-alert-arrives-under world :playwright)))))

(deftest ^:e2e leaving-a-page-that-asks-first-etaoin
  (if-not h/live?
    (is true "skipped — SHIFTLEFTER_LIVE_WEBDRIVER not set")
    (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [:timers] :path "/timers"}
                    (fn [world] (check-leaving-a-page-that-asks-first world :etaoin)))))

(deftest ^:e2e leaving-a-page-that-asks-first-playwright
  (if-not h/live-playwright?
    (is true "skipped — SHIFTLEFTER_LIVE_PLAYWRIGHT not set")
    (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [:timers] :path "/timers" :adapter :playwright}
                    (fn [world] (check-leaving-a-page-that-asks-first world :playwright)))))
