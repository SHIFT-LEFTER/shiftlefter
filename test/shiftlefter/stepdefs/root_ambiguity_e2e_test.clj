(ns shiftlefter.stepdefs.root-ambiguity-e2e-test
  "sl-xcrv (Chair 11-25, superseding sl-ynav), live on both backends: on the
   fixture `/twins/carts` page — the header's mini-cart ($10, one item) and
   the page cart ($30, three items), both `div.cart` — an intent whose :root
   is `.cart` is `:intent/ambiguous-root` at once, never the mini-cart's
   total; a :cardinality :one collection that finds both is
   `:intent/ambiguous-collection`. Each way out the error names reads the
   page cart. Gated like every live test."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing use-fixtures]]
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

(defn- invoke-step
  "Invoke the stepdef `text` binds (ambiguous_element_e2e_test's helper)."
  [text ctx]
  (let [stepdef (first (filter #(re-matches (:pattern %) text) (registry/all-stepdefs)))
        _ (when-not stepdef (throw (ex-info (str "no stepdef binds: " text) {})))
        matcher (doto (re-matcher (:pattern stepdef) text) (.matches))
        raw (mapv #(.group matcher %) (range 1 (inc (.groupCount matcher))))
        kinds (bind/default-slot-kinds (:metadata stepdef) (count raw))
        normalized (bindings/normalize-captures raw kinds ctx)
        _ (when-let [err (:error normalized)] (throw (ex-info (:message err) err)))
        captures (:ok normalized)
        args (if (= (:arity stepdef) (inc (count captures))) (into [ctx] captures) captures)]
    (apply (:fn stepdef) args)))

(defn- outcome [f]
  (let [t0 (System/nanoTime)
        r (try (f) [:ok nil]
               (catch Throwable t
                 (let [d (ex-data t)]
                   [(or (some-> d :errors first :type) (:type d) (get-in d [:last-error :type])
                        (.getSimpleName (class t)))
                    (ex-message t)])))]
    (conj r (/ (- (System/nanoTime) t0) 1e6))))

(defn- check-carts [{:keys [browser intents]} adapter]
  (with-redefs [intent-state/get-intents (constantly intents)]
    (let [ctx (-> (cap/assoc-capability {} :web browser :ephemeral :alice)
                  (cap/assoc-run-interfaces {:web {:type :web :adapter adapter :config {}}}))]
      (doseq [[text expected] [[":alice should see Cart.total with text '$10'" :intent/ambiguous-root]
                               [":alice should see Cart.total" :intent/ambiguous-root]
                               [":alice should see 1 Cart.item elements" :intent/ambiguous-root]
                               [":alice clicks Cart.total" :intent/ambiguous-root]
                               [":alice should see Header.cart.total" :intent/ambiguous-collection]]]
        (testing text
          (let [[kind msg ms] (outcome #(invoke-step text ctx))]
            (println (str "[sl-xcrv] " (name adapter) " " text " → " kind
                          (when msg (str " — " (first (str/split-lines msg)))) " (" (long ms) " ms)"))
            (is (= expected kind) (str msg))
            (is (str/includes? (str msg) "2") "the count is named")
            (is (< ms 2500.0) (str "fails at once, never retried (" (long ms) " ms)")))))
      (testing "every way out reads the page cart"
        (doseq [text [":alice should see MiniCart.total with text '$10'"
                      ":alice should see PageCart.total with text '$30'"
                      ":alice should see SecondCart.total with text '$30'"
                      ":alice should see Shop.cart[2].total with text '$30'"
                      ":alice should see 3 Shop.cart[2].item elements"
                      ":alice should see Shop.cart[1].total with text '$10'"
                      ":alice should see Checkout.cart.total with text '$30'"]]
          (testing text
            (is (= :ok (first (outcome #(invoke-step text ctx)))))))))))

(deftest ^:e2e root-ambiguity-etaoin
  (if-not h/live?
    (is true "skipped — SHIFTLEFTER_LIVE_WEBDRIVER not set")
    (h/run-against* {:intents-dir "test/fixtures/carts/intents" :pages [:twins] :path "/twins/carts"}
                    (fn [world] (check-carts world :etaoin)))))

(deftest ^:e2e root-ambiguity-playwright
  (if-not h/live-playwright?
    (is true "skipped — SHIFTLEFTER_LIVE_PLAYWRIGHT not set")
    (h/run-against* {:intents-dir "test/fixtures/carts/intents" :pages [:twins] :path "/twins/carts" :adapter :playwright}
                    (fn [world] (check-carts world :playwright)))))
