(ns shiftlefter.stepdefs.identity-error-e2e-test
  "The live pair for sl-9qli: `:identity-drift :error` against the locator
   playground's elements page on both backends. A glossary declares the
   real Save button (`el.button`, computed `button \"Save changes\"`) under a
   stale name — the sample report's DRIFT row — and `should see` on it FAILS
   with the lint line and class :assertion at :error, while the same step at
   :warn passes and only records the lint. Both backends reach the one throw
   site in browser.identity/check!; the backends differ only in how they
   read. Gated like every live test."
  (:require [babashka.fs :as fs]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.capabilities.ctx :as cap]
            [shiftlefter.demo.fixture.frames]
            [shiftlefter.demo.fixture.playground]
            [shiftlefter.examples.e2e-helpers :as h]
            [shiftlefter.intent.identity :as id]
            [shiftlefter.intent.state :as intent-state]
            [shiftlefter.step :as step]
            [shiftlefter.stepdefs.browser]
            [shiftlefter.stepengine.bind :as bind]
            [shiftlefter.stepengine.bindings :as bindings]
            [shiftlefter.stepengine.registry :as registry]))

(def ^:private glossary
  "Elements.save = the real pair (confirms); Elements.placeOrder = the same
   button under a stale declared name (drifts)."
  (pr-str {:intent "Elements"
           :elements {:save       {:bindings {:web {:testid "el.button"}} :role "button" :name "Save changes"}
                      :placeOrder {:bindings {:web {:testid "el.button"}} :role "button" :name "Place order"}}}))

(defn- find-stepdef [text]
  (first (filter #(re-matches (:pattern %) text) (registry/all-stepdefs))))

(defn- invoke!
  "Run builtin step `text` against the live `browser` at enforcement `level`.
   Returns {:outcomes [...] :thrown e-or-nil}."
  [browser text level]
  (let [outcomes (atom [])
        ctx (-> (cap/assoc-capability {} :web browser :ephemeral :alice)
                (cap/assoc-run-enforcement {:identity-drift level}))
        stepdef (find-stepdef text)
        _ (is (some? stepdef) (str "builtin stepdef for " text))
        matcher (doto (re-matcher (:pattern stepdef) text) (.matches))
        raw (mapv #(.group matcher %) (range 1 (inc (.groupCount matcher))))
        kinds (bind/default-slot-kinds (:metadata stepdef) (count raw))
        captures (:ok (bindings/normalize-captures raw kinds ctx))
        args (if (= (:arity stepdef) (inc (count captures))) (into [ctx] captures) captures)
        thrown (binding [step/*identity-outcomes* outcomes
                         shiftlefter.stepdefs.browser/*retry-timeout-ms* 1500]
                 (try (apply (:fn stepdef) args) nil
                      (catch Exception e e)))]
    {:outcomes @outcomes :thrown thrown}))

(defn- check-error-level [browser]
  (let [dir (fs/create-temp-dir {:prefix "identity-error-e2e-"})]
    (try
      (registry/clear-registry!)
      (require 'shiftlefter.stepdefs.browser :reload)
      (spit (str (fs/file dir "elements.edn")) glossary)
      (intent-state/reload-intents! (str dir))
      (testing "a confirmed declaration passes at :error, nothing lifted"
        (let [{:keys [outcomes thrown]} (invoke! browser ":alice should see Elements.save" :error)]
          (is (nil? thrown) (some-> thrown ex-message))
          (is (nil? (id/lift-findings outcomes :passed)))))
      (testing "the DRIFT row at :error fails the step with the finding, class :assertion, after polling"
        (let [{:keys [outcomes thrown]} (invoke! browser ":alice should see Elements.placeOrder" :error)
              data (ex-data thrown)]
          (is (some? thrown) "the step failed")
          (is (= :identity/drift (:type data)))
          (is (= :assertion (:error/class data)))
          (is (str/starts-with? (ex-message thrown)
                                "identity drift for Elements.placeOrder: declared button \"Place order\", found button \"Save changes\"")
              (ex-message thrown))
          (is (>= (:attempts data) 2) "it polled before failing")
          (is (= [:identity/drift] (mapv :type (id/lift-findings outcomes :failed)))
              "the finding still rides for the orange line and the tally")))
      (testing "the same step at :warn passes and only records the lint"
        (let [{:keys [outcomes thrown]} (invoke! browser ":alice should see Elements.placeOrder" :warn)]
          (is (nil? thrown) (some-> thrown ex-message))
          (is (= [:identity/drift] (mapv :type (id/lift-findings outcomes :passed))))))
      (testing "an action on the DRIFT row at :error never clicks"
        (let [{:keys [thrown]} (invoke! browser ":alice clicks Elements.placeOrder" :error)]
          (is (= :identity/drift (:type (ex-data thrown))))))
      (finally
        (intent-state/clear-intents!)
        (fs/delete-tree dir)))))

(deftest ^:e2e identity-error-level-etaoin
  (if-not h/live?
    (is true "skipped — SHIFTLEFTER_LIVE_WEBDRIVER not set")
    (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [:playground] :path "/playground/elements"}
                    (fn [{:keys [browser]}] (check-error-level browser)))))

(deftest ^:e2e identity-error-level-playwright
  (if-not h/live-playwright?
    (is true "skipped — SHIFTLEFTER_LIVE_PLAYWRIGHT not set")
    (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [:playground] :path "/playground/elements" :adapter :playwright}
                    (fn [{:keys [browser]}] (check-error-level browser)))))

;; -----------------------------------------------------------------------------
;; Inside a frame (sl-y8u0, Warden 0.5.8): Playwright built a Page's role
;; options for a Frame's getByRole, so every read in a frame errored and
;; read :unverified, and :error never failed a drift there.
;; -----------------------------------------------------------------------------

(def ^:private frame-glossary
  "Frames.pay = the outer frame's real Pay button (confirms); Frames.payStale
   = the same button under a stale declared name (drifts)."
  (pr-str {:intent "Frames"
           :elements {:pay      {:bindings {:web {:testid "pay"}} :role "button" :name "Pay"}
                      :payStale {:bindings {:web {:testid "pay"}} :role "button" :name "Place order"}}}))

(defn- check-error-level-in-a-frame [browser]
  (let [dir (fs/create-temp-dir {:prefix "identity-frame-e2e-"})]
    (try
      (registry/clear-registry!)
      (require 'shiftlefter.stepdefs.browser :reload)
      (spit (str (fs/file dir "frames.edn")) frame-glossary)
      (intent-state/reload-intents! (str dir))
      (is (nil? (:thrown (invoke! browser ":alice switches to frame {:id \"outer\"}" :error))))
      (testing "a confirmed declaration inside the frame is READ, not unverified, and passes at :error"
        (let [{:keys [outcomes thrown]} (invoke! browser ":alice should see Frames.pay" :error)]
          (is (nil? thrown) (some-> thrown ex-message))
          (is (seq outcomes) "the read was recorded")
          (is (not-any? #(= :identity/unverified (:type %)) (id/lift-findings outcomes :passed))
              (pr-str outcomes))
          (is (nil? (id/lift-findings outcomes :passed)))))
      (testing "the stale name inside the frame fails at :error as drift, class :assertion"
        (let [{:keys [thrown]} (invoke! browser ":alice should see Frames.payStale" :error)
              data (ex-data thrown)]
          (is (= :identity/drift (:type data)) (some-> thrown ex-message))
          (is (= :assertion (:error/class data)))
          (is (str/starts-with? (str (ex-message thrown))
                                "identity drift for Frames.payStale: declared button \"Place order\", found button \"Pay\""))))
      (testing "a click on the drifted button at :error never fires"
        (is (= :identity/drift (:type (ex-data (:thrown (invoke! browser ":alice clicks Frames.payStale" :error))))))
        (is (nil? (:thrown (invoke! browser ":alice should not see {:id \"paid\"}" :error)))
            "no #paid: the click was not sent"))
      (finally
        (intent-state/clear-intents!)
        (fs/delete-tree dir)))))

(deftest ^:e2e identity-error-level-in-a-frame-etaoin
  (if-not h/live?
    (is true "skipped — SHIFTLEFTER_LIVE_WEBDRIVER not set")
    (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [:frames] :path "/frames"}
                    (fn [{:keys [browser]}] (check-error-level-in-a-frame browser)))))

(deftest ^:e2e identity-error-level-in-a-frame-playwright
  (if-not h/live-playwright?
    (is true "skipped — SHIFTLEFTER_LIVE_PLAYWRIGHT not set")
    (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [:frames] :path "/frames" :adapter :playwright}
                    (fn [{:keys [browser]}] (check-error-level-in-a-frame browser)))))
