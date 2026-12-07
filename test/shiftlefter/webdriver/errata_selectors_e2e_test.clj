(ns shiftlefter.webdriver.errata-selectors-e2e-test
  "sl-gtqw: the live pins of two errata entries (docs/INSTALL-TIERS.md §
   Errata), each answer printed as a `[sl-gtqw]` line on both backends.

   errata sl-j4f1 — WebDriver refuses to switch into a frame given as ANY
   element handle, not only a collection member: an indexed flat element
   (`Twins.frame[2]`) is refused by name there and switched into on
   Playwright; a raw `{:css}` locator naming one iframe switches on both.

   errata sl-gtqw — Playwright's own selector engine: on its flat path a
   CSS locator pierces an OPEN shadow root and accepts Playwright-only
   pseudo-classes (`:has-text(…)`); WebDriver's W3C CSS does neither (the
   shadow control is not found; the pseudo-class is an invalid selector).
   A CLOSED shadow root is unreachable on both."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing use-fixtures]]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.capabilities.ctx :as cap]
            [shiftlefter.demo.fixture.playground]
            [shiftlefter.demo.fixture.twins]
            [shiftlefter.examples.e2e-helpers :as h]
            [shiftlefter.intent.state :as intent-state]
            [shiftlefter.stepengine.bind :as bind]
            [shiftlefter.stepengine.bindings :as bindings]
            [shiftlefter.stepengine.registry :as registry]))

(use-fixtures :once
  (fn [f]
    (registry/clear-registry!)
    (require 'shiftlefter.stepdefs.browser :reload)
    (f)))

(defn- invoke-step [text ctx]
  (let [stepdef (first (filter #(re-matches (:pattern %) text) (registry/all-stepdefs)))
        matcher (re-matcher (:pattern stepdef) text)
        _ (.matches matcher)
        raw (mapv #(.group matcher %) (range 1 (inc (.groupCount matcher))))
        kinds (bind/default-slot-kinds (:metadata stepdef) (count raw))
        captures (:ok (bindings/normalize-captures raw kinds ctx))
        args (if (= (:arity stepdef) (inc (count captures))) (into [ctx] captures) captures)]
    (apply (:fn stepdef) args)))

(defn- outcome [f]
  (try [:ok (f)] (catch Throwable t [:threw (first (str/split-lines (str (ex-message t))))])))

(defn- say [adapter what [kind v]]
  ;; a step returns the whole ctx: print only that it passed
  (println (str "[sl-gtqw] " (name adapter) " " what " → "
                (cond (not= :ok kind) (str "THREW " v) (map? v) "ok" :else (pr-str v)))))

(defn- frames [{:keys [browser intents]} adapter]
  (with-redefs [intent-state/get-intents (constantly intents)]
    (let [ctx (-> (cap/assoc-capability {} :web browser :ephemeral :alice)
                  (cap/assoc-run-interfaces {:web {:type :web :adapter adapter :config {}}}))
          indexed (outcome #(invoke-step ":alice switches to frame Twins.frame[2]" ctx))]
      (say adapter "switches to frame Twins.frame[2]" indexed)
      (testing "errata sl-j4f1: an indexed flat element is a handle — refused by name on WebDriver, switched on Playwright"
        (if (= :etaoin adapter)
          (is (and (= :threw (first indexed)) (str/includes? (second indexed) "does not support {:el} handle targets")) (pr-str indexed))
          (is (= :ok (first indexed)) (pr-str indexed))))
      (bp/switch-to-main-frame! browser)
      (let [raw (outcome #(invoke-step ":alice switches to frame {:css \"iframe.twin-frame:last-of-type\"}" ctx))]
        (say adapter "switches to frame {:css \"iframe.twin-frame:last-of-type\"}" raw)
        (testing "the way out: a raw locator naming ONE iframe switches on both"
          (is (= :ok (first raw)) (pr-str raw))))
      (bp/switch-to-main-frame! browser))))

(defn- selectors [{:keys [browser]} adapter]
  (let [open-shadow (outcome #(bp/visible? browser {:q {:css "[data-testid='wild.shadowOpen']"}}))
        closed-shadow (outcome #(bp/visible? browser {:q {:css "[data-testid='wild.shadowClosed']"}}))
        has-text (outcome #(bp/element-count browser {:q {:css "button:has-text('Inside open shadow')"}}))]
    (say adapter "visible? open shadow control" open-shadow)
    (say adapter "visible? closed shadow control" closed-shadow)
    (say adapter "count button:has-text('Inside open shadow')" has-text)
    (testing "errata sl-gtqw: an OPEN shadow root — pierced on Playwright, not on WebDriver"
      (is (= [:ok (= :playwright adapter)] open-shadow)))
    (testing "a CLOSED shadow root is unreachable on both"
      (is (= [:ok false] closed-shadow)))
    (testing "a Playwright-only pseudo-class — counted on Playwright, an invalid selector on WebDriver"
      (if (= :playwright adapter)
        (is (= [:ok 1] has-text))
        (is (and (= :threw (first has-text)) (re-find #"(?i)invalid selector" (second has-text))) (pr-str has-text))))))

(deftest ^:e2e errata-pins-etaoin
  (if-not h/live?
    (is true "skipped — SHIFTLEFTER_LIVE_WEBDRIVER not set")
    (do (h/run-against* {:intents-dir "test/fixtures/twins/intents" :pages [:twins] :path "/twins"}
                        (fn [w] (frames w :etaoin)))
        (h/run-against* {:intents-dir "test/fixtures/twins/intents" :pages [:playground] :path "/playground/wild"}
                        (fn [w] (selectors w :etaoin))))))

(deftest ^:e2e errata-pins-playwright
  (if-not h/live-playwright?
    (is true "skipped — SHIFTLEFTER_LIVE_PLAYWRIGHT not set")
    (do (h/run-against* {:intents-dir "test/fixtures/twins/intents" :pages [:twins] :path "/twins" :adapter :playwright}
                        (fn [w] (frames w :playwright)))
        (h/run-against* {:intents-dir "test/fixtures/twins/intents" :pages [:playground] :path "/playground/wild" :adapter :playwright}
                        (fn [w] (selectors w :playwright))))))
