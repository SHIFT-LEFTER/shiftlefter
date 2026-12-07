(ns shiftlefter.stepdefs.select-option-parity-e2e-test
  "sl-urgg: `selects X from Y` selects the SAME option on both backends —
   the option whose label (its label attribute, else its whitespace-
   collapsed text) or value equals X exactly; the first in document order
   when two do. Before, WebDriver took the first option whose text
   CONTAINED X (\"Red\" picked \"Dark Red\") and missed a value. Each
   answer is read back with get-value and printed as a `[sl-urgg]` line.
   Gated like every live test."
  (:require [clojure.test :refer [deftest is testing use-fixtures]]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.capabilities.ctx :as cap]
            [shiftlefter.demo.fixture.choices]
            [shiftlefter.examples.e2e-helpers :as h]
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

(def ^:private colour {:q {:css "#colour"}})

(def ^:private cases
  "[what is named, the value that must be selected]"
  [["Red" "red"]                      ; not "Dark Red", which comes first
   ["blue" "blue"]                    ; by value
   ["Blue" "blue"]                    ; by label
   ["Green tea" "green-tea"]          ; the label is the collapsed text
   ["Teal" "teal"]                    ; the label attribute, not the text
   ["Twin" "twin-1"]])                ; two share the label: the first

(defn- check [{:keys [browser]} adapter]
  (let [ctx (-> (cap/assoc-capability {} :web browser :ephemeral :alice)
                (cap/assoc-run-interfaces {:web {:type :web :adapter adapter
                                                 :config {:timing {:deadline-ms 1500 :interval-ms 50}}}}))]
    (doseq [[named expect] cases]
      (testing named
        (let [r (try (invoke-step (str ":alice selects '" named "' from {:css \"#colour\"}") ctx) :ok
                     (catch Throwable t (ex-message t)))
              v (bp/get-value browser colour)]
          (println (str "[sl-urgg] " (name adapter) " selects '" named "' → " (pr-str v)
                        (when (not= :ok r) (str " (threw: " r ")"))))
          (is (= :ok r) (str r))
          (is (= expect v)))))
    (testing "a substring names no option: it fails on both, never selecting a longer one"
      (bp/select! browser colour "Pick one")
      (let [r (try (invoke-step ":alice selects 'Re' from {:css \"#colour\"}" ctx) :ok
                   (catch Throwable t (ex-message t)))]
        (println (str "[sl-urgg] " (name adapter) " selects 'Re' → " (pr-str (bp/get-value browser colour))
                      " (" (if (= :ok r) "did not throw" (str "threw: " (subs (str r) 0 (min 80 (count (str r)))))) ")"))
        (is (not= :ok r) "no option is labelled or valued 'Re'")
        (is (= "none" (bp/get-value browser colour)) "nothing was selected")))))

(deftest ^:e2e select-option-parity-etaoin
  (if-not h/live?
    (is true "skipped — SHIFTLEFTER_LIVE_WEBDRIVER not set")
    (h/run-against* {:intents-dir "test/fixtures/twins/intents" :pages [:choices] :path "/choices"}
                    (fn [world] (check world :etaoin)))))

(deftest ^:e2e select-option-parity-playwright
  (if-not h/live-playwright?
    (is true "skipped — SHIFTLEFTER_LIVE_PLAYWRIGHT not set")
    (h/run-against* {:intents-dir "test/fixtures/twins/intents" :pages [:choices] :path "/choices" :adapter :playwright}
                    (fn [world] (check world :playwright)))))
