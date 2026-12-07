(ns shiftlefter.stepdefs.address-capture-e2e-test
  "The live pair for sl-rl57 on the fixture `:spa` page: a capture from the
   page address issued the instant the publish click returns waits for
   the address to move (the page pushStates 400 ms later), each of the four
   frames reads its part, and the captured path — with an apostrophe in
   the slug — round-trips through `opens the browser to {path}` to the
   same page, identically on both backends; and `should be on` issued
   straight after the click waits for the address to move (the Playwright
   adapter's pump). Drives the real stepdefs over a real browser; gated
   like every live test."
  (:require [clojure.test :refer [deftest is testing use-fixtures]]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.capabilities.ctx :as cap]
            [shiftlefter.demo.fixture.spa :as spa]
            [shiftlefter.examples.e2e-helpers :as h]
            [shiftlefter.intent.shape :as shape]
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

(defn- bound [ctx k] (get-in ctx [:sl/bindings k]))

(def ^:private heading {:q {:css "#heading"}})

(defn- check-address-capture [{:keys [browser base-url]} adapter]
  (let [ctx (-> (cap/assoc-capability {} :web browser :ephemeral :alice)
                (cap/assoc-run-interfaces
                 {:web {:type :web :adapter adapter :config {:base-url base-url}}}))]
    (is (= "Editor" (bp/get-text browser heading)))
    (bp/click! browser {:q {:css "#publish"}})
    (testing "issued at once, the capture waits for the address to move"
      (let [t0 (System/nanoTime)
            ctx (invoke-step ":alice captures the page address matching /(?<articlePath>\\/spa\\/article\\/[^?#]+)/" ctx)
            waited-ms (/ (- (System/nanoTime) t0) 1e6)]
        (is (= "/spa/article/bob's-first-post" (bound ctx :articlePath)))
        (is (< 100.0 waited-ms) "the address was not there when the click returned")
        (is (= "Published" (bp/get-text browser heading)))
        (testing "the other three frames read their part of the moved address"
          (let [ctx (-> ctx
                        (as-> c (invoke-step ":alice captures the page address matching /(?<whole>.*)/" c))
                        (as-> c (invoke-step ":alice captures the page address path matching /(?<path>.*)/" c))
                        (as-> c (invoke-step ":alice captures the page address parameter 'lang' matching /(?<lang>.*)/" c))
                        (as-> c (invoke-step ":alice captures the decoded page address parameter 'lang' matching /(?<langText>.*)/" c))
                        (as-> c (invoke-step ":alice captures the page address parameter 'flag' matching /(?<flag>.*)/" c))
                        (as-> c (invoke-step ":alice captures the page address parameter 'empty' matching /(?<empty>.*)/" c))
                        (as-> c (invoke-step ":alice captures the page address fragment matching /(?<anchor>.*)/" c)))]
            (is (= (str base-url spa/destination) (bound ctx :whole)))
            (is (= "/spa/article/bob's-first-post" (bound ctx :path)))
            (is (= "en%20gb" (bound ctx :lang)) "raw, as in the address (sl-1f1f)")
            (is (= "en gb" (bound ctx :langText)) "decoded, for text")
            (is (= "" (bound ctx :flag)))
            (is (= "" (bound ctx :empty)))
            (is (= "top" (bound ctx :anchor)))
            (testing "the captured path lands on the same page (Tower condition 4)"
              (invoke-step ":alice opens the browser to {path}" ctx)
              (is (= "Article: bob's-first-post" (bp/get-text browser heading)))
              (is (map? (invoke-step ":alice should be on {path}" ctx)))
              (is (map? (invoke-step ":alice should be on {articlePath}" ctx))))
            (testing "and so does the whole address"
              (bp/open-to! browser (str base-url "/spa"))
              (is (= "Editor" (bp/get-text browser heading)))
              (invoke-step ":alice opens the browser to {whole}" ctx)
              (is (= "Article: bob's-first-post" (bp/get-text browser heading)))
              (is (map? (invoke-step ":alice should be on {whole}" ctx))))))))))

(defn- check-raw-and-decoded [{:keys [browser base-url]} adapter]
  ;; sl-1f1f / sl-b6dg, live: the raw frame keeps exactly what the address
  ;; holds; the decoded frame applies the WHATWG rule; and an address part
  ;; captures through an element's :shape (an empty :web binding).
  (let [ctx (-> (cap/assoc-capability {} :web browser :ephemeral :alice)
                (cap/assoc-run-interfaces
                 {:web {:type :web :adapter adapter :config {:base-url base-url}}}))
        intents {:lookup {["Url" "token"] {:bindings {:web {}}
                                           :shape (:ok (shape/analyze-shape "token" "^(\\w+)$"))}}
                 :regions {"Url" {:elements #{"token"}}} :boundaries {} :def-sites {}}]
    (bp/open-to! browser (str base-url "/spa?plus=ab+cd&real=ab%2Bcd&amp=a%26b&cafe=caf%C3%A9&t=abc123"))
    (let [read (fn [frame k] (bound (invoke-step (str ":alice captures " frame " '" k "' matching /(?<v>.*)/") ctx) :v))]
      (println (str "[sl-1f1f] " (name adapter) " address: " (bp/get-url browser)))
      (testing "raw: exactly as in the address"
        (is (= ["ab+cd" "ab%2Bcd" "a%26b" "caf%C3%A9"]
               (mapv #(read "the page address parameter" %) ["plus" "real" "amp" "cafe"]))))
      (testing "decoded: the WHATWG rule"
        (is (= ["ab cd" "ab+cd" "a&b" "café"]
               (mapv #(read "the decoded page address parameter" %) ["plus" "real" "amp" "cafe"])))))
    (testing "sl-b6dg: an address part captured through an element's :shape"
      (let [text ":alice captures the page address parameter 't' matching Url.token"
            stepdef (find-stepdef text)
            matcher (doto (re-matcher (:pattern stepdef) text) (.matches))
            raw (mapv #(.group matcher %) (range 1 (inc (.groupCount matcher))))
            kinds (bind/default-slot-kinds (:metadata stepdef) (count raw))
            normalized (bindings/normalize-captures raw kinds ctx {:intents intents :interface :web})
            ctx' (apply (:fn stepdef) (into [ctx] (:ok normalized)))]
        (is (nil? (:error normalized)) (pr-str (:error normalized)))
        (is (= "abc123" (bound ctx' :token)))))))

(deftest ^:e2e raw-and-decoded-parameters-etaoin
  (if-not h/live?
    (is true "skipped — SHIFTLEFTER_LIVE_WEBDRIVER not set")
    (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [:spa] :path "/spa"}
                    (fn [world] (check-raw-and-decoded world :etaoin)))))

(deftest ^:e2e raw-and-decoded-parameters-playwright
  (if-not h/live-playwright?
    (is true "skipped — SHIFTLEFTER_LIVE_PLAYWRIGHT not set")
    (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [:spa] :path "/spa" :adapter :playwright}
                    (fn [world] (check-raw-and-decoded world :playwright)))))

(defn- check-should-be-on-after-the-click
  "The latent case the capture exposed (Tower, sl-rl57): `should be on`
   issued straight after the single-page click, nothing between them that
   reaches the driver. On Playwright, `Page.url()` is answered locally by
   the Java client, so without the adapter's pump the assertion would spin
   on the address being left until its deadline."
  [{:keys [browser base-url]} adapter]
  (let [ctx (-> (cap/assoc-capability {} :web browser :ephemeral :alice)
                (cap/assoc-run-interfaces
                 {:web {:type :web :adapter adapter :config {:base-url base-url}}}))]
    (bp/click! browser {:q {:css "#publish"}})
    (let [t0 (System/nanoTime)
          ;; region match = path + fragment; the apostrophe is doubled in a
          ;; quoted literal (sl-jlqz)
          ctx' (invoke-step ":alice should be on '/spa/article/bob''s-first-post#top'" ctx)
          waited-ms (/ (- (System/nanoTime) t0) 1e6)]
      (is (map? ctx'))
      (is (< 100.0 waited-ms) "the assertion waited for the address to move; it was not there when the click returned")
      (is (= "Published" (bp/get-text browser heading))))))

(deftest ^:e2e should-be-on-after-the-click-etaoin
  (if-not h/live?
    (is true "skipped — SHIFTLEFTER_LIVE_WEBDRIVER not set")
    (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [:spa] :path "/spa"}
                    (fn [world] (check-should-be-on-after-the-click world :etaoin)))))

(deftest ^:e2e should-be-on-after-the-click-playwright
  (if-not h/live-playwright?
    (is true "skipped — SHIFTLEFTER_LIVE_PLAYWRIGHT not set")
    (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [:spa] :path "/spa" :adapter :playwright}
                    (fn [world] (check-should-be-on-after-the-click world :playwright)))))

(deftest ^:e2e address-capture-etaoin
  (if-not h/live?
    (is true "skipped — SHIFTLEFTER_LIVE_WEBDRIVER not set")
    (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [:spa] :path "/spa"}
                    (fn [world] (check-address-capture world :etaoin)))))

(deftest ^:e2e address-capture-playwright
  (if-not h/live-playwright?
    (is true "skipped — SHIFTLEFTER_LIVE_PLAYWRIGHT not set")
    (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [:spa] :path "/spa" :adapter :playwright}
                    (fn [world] (check-address-capture world :playwright)))))
