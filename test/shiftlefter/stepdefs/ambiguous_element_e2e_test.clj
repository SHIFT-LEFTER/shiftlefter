(ns shiftlefter.stepdefs.ambiguous-element-e2e-test
  "sl-jmks, ruling A (strict everywhere): a single-element step whose locator
   matches TWO elements fails on both backends with `:intent/ambiguous-element`,
   naming the step's reference — at once, never retried (Tower's verdict). On
   the fixture `:twins` page: plain top-level intent elements (the flat path:
   no collection, no index) and raw `{:css …}` locators, every single-element
   step family; the lone control still works and the count steps still count
   both. Each backend's answer is printed as a `[sl-jmks]` line, so the red
   run (before the fix) records what each did — Playwright's `isVisible`
   included. Gated like every live test."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing use-fixtures]]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.capabilities.ctx :as cap]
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

(defn- outcome
  "[kind message ms]: kind :ok, or the error's type (the step's own, or a
   poll timeout's last error)."
  [f]
  (let [t0 (System/nanoTime)
        r (try (f) [:ok nil]
               (catch Throwable t
                 (let [d (ex-data t)]
                   [(or (:type d) (get-in d [:last-error :type]) (.getSimpleName (class t)))
                    (ex-message t)])))]
    (conj r (/ (- (System/nanoTime) t0) 1e6))))

(def ^:private twin-steps
  "Every single-element step family, on locators that match two elements."
  [":alice clicks Twins.button"
   ":alice fills Twins.field with 'x'"
   ":alice should see Twins.text"
   ":alice should see Twins.text with text 'First twin text'"
   ":alice should see Twins.field with value 'one'"
   ":alice should see Twins.button with attribute 'type' equal to 'button'"
   ":alice should see Twins.button enabled"
   ":alice should see Twins.text matching /twin text/"
   ":alice should not see Twins.text"
   ":alice switches to frame Twins.frame"
   ":alice clicks {:css \"button.twin\"}"
   ":alice should see {:css \"p.twin-text\"} with text 'First twin text'"])

(defn- check-twins [{:keys [browser intents]} adapter]
  (with-redefs [intent-state/get-intents (constantly intents)]
    (let [ctx (-> (cap/assoc-capability {} :web browser :ephemeral :alice)
                  (cap/assoc-run-interfaces {:web {:type :web :adapter adapter :config {}}}))]
      (testing "the adapter's own visible? on a query matching two (the red run records it)"
        (let [[kind msg] (outcome #(bp/visible? browser {:q {:css "p.twin-text"}}))]
          (println (str "[sl-jmks] " (name adapter) " bp/visible? on two → " kind
                        (when msg (str " — " (first (str/split-lines msg))))))))
      (doseq [text twin-steps]
        (testing text
          (bp/switch-to-main-frame! browser)
          (let [[kind msg ms] (outcome #(invoke-step text ctx))]
            (println (str "[sl-jmks] " (name adapter) " " text " → " kind
                          (when msg (str " — " (first (str/split-lines msg)))) " (" (long ms) " ms)"))
            (is (= :intent/ambiguous-element kind) (str "loud on both backends: " msg))
            (is (str/includes? (str msg) "matched 2 elements") msg)
            (is (str/includes? (str msg) (if (str/includes? text "{:css")
                                           (re-find #"\{:css \"[^\"]+\"\}" text)
                                           (re-find #"Twins\.[a-z]+" text)))
                "the message names the step's reference")
            (is (< ms 2500.0) (str "fails at once, never retried (" (long ms) " ms)")))))
      (testing "the intent message names the element, in the collection path's words"
        (let [[_ msg] (outcome #(invoke-step ":alice should see Twins.text" ctx))]
          (is (str/includes? (str msg) "element 'text' matched 2 elements but no index was given — add [n]"))))
      (bp/switch-to-main-frame! browser)
      (testing "one match still works"
        (is (= [:ok nil] (subvec (outcome #(invoke-step ":alice clicks Twins.lone" ctx)) 0 2)))
        (is (= "lone" (bp/get-text browser {:q {:css "#clicked"}}))))
      (testing "the count steps count every match (condition 3)"
        (is (= :ok (first (outcome #(invoke-step ":alice should see 2 Twins.button elements" ctx)))))
        (is (= :ok (first (outcome #(invoke-step ":alice should see 2 {:css \"button.twin\"} elements" ctx))))))
      (testing "sl-innr: an ambiguous drag names the END that matched two"
        (bp/switch-to-main-frame! browser)
        (let [[kind msg] (outcome #(invoke-step ":alice drags Twins.lone to Twins.button" ctx))]
          (println (str "[sl-innr] " (name adapter) " drag to two → " kind " — " (first (str/split-lines (str msg)))))
          (is (= :intent/ambiguous-element kind))
          (is (str/starts-with? (str msg) "Twins.button:") "the target's reference, not the source's"))
        (let [[kind msg] (outcome #(invoke-step ":alice drags Twins.button to Twins.lone" ctx))]
          (is (= :intent/ambiguous-element kind))
          (is (str/starts-with? (str msg) "Twins.button:") "the source's reference when the source matched two")))
      (testing "sl-t0h4: the declared-identity read of two matches is ambiguity, on both backends"
        (bp/switch-to-main-frame! browser)
        (let [[kind msg] (outcome #(bp/computed-identity browser {:q {:css "button.twin"}} {:role "button" :name "Twin"}))]
          (println (str "[sl-t0h4] " (name adapter) " identity read on two → " kind " — " (first (str/split-lines (str msg)))))
          (is (= :browser/ambiguous-target kind) "never the first one's identity"))
        (let [[kind] (outcome #(bp/computed-identity browser {:q {:css "#lone"}} {:role "button" :name "Lone"}))]
          (is (= :ok kind) "one match is read as before")))
      (testing "nothing was clicked by an ambiguous click"
        (is (= "lone" (bp/get-text browser {:q {:css "#clicked"}})))))))

(deftest ^:e2e ambiguous-element-etaoin
  (if-not h/live?
    (is true "skipped — SHIFTLEFTER_LIVE_WEBDRIVER not set")
    (h/run-against* {:intents-dir "test/fixtures/twins/intents" :pages [:twins] :path "/twins"}
                    (fn [world] (check-twins world :etaoin)))))

(deftest ^:e2e ambiguous-element-playwright
  (if-not h/live-playwright?
    (is true "skipped — SHIFTLEFTER_LIVE_PLAYWRIGHT not set")
    (h/run-against* {:intents-dir "test/fixtures/twins/intents" :pages [:twins] :path "/twins" :adapter :playwright}
                    (fn [world] (check-twins world :playwright)))))
