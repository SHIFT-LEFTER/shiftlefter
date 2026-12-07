(ns shiftlefter.demo.fixture.scoped-xpath-e2e-test
  "sl-gojo (Warden 0.5.8), the live parity pair: inside an element scope an
   XPath returns only elements inside it, on both backends, in every form —
   absolute (`//x`), document-positional (`(//x)[1]`) and upward (`../x`).
   Over /playground/nesting's Quoted posts (post 1: alice, quoting bob;
   post 2: carol) with a test-only glossary: Feed owns the two top-level
   posts as Card instances, and Card declares NO collections, so the
   resolver hands the adapter the scoped XPath unpruned — the path that,
   before the fix, searched the whole document on WebDriver and let the
   positional and upward forms out of the scope on Playwright.

   `SL_XPATH_TIMING=1` prints the per-lookup cost of the in-scope filter
   beside a CSS twin on the native path (the measurement Tower asked for)."
  (:require [babashka.fs :as fs]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.capabilities.ctx :as cap]
            [shiftlefter.demo.fixture.playground]
            [shiftlefter.examples.e2e-helpers :as h]
            [shiftlefter.intent.state :as intent-state]
            [shiftlefter.step :as step]
            [shiftlefter.stepdefs.browser]
            [shiftlefter.stepengine.bind :as bind]
            [shiftlefter.stepengine.bindings :as bindings]
            [shiftlefter.stepengine.registry :as registry]))

(def ^:private glossary
  {"feed.edn" (pr-str {:intent "Feed"
                       :collections {:posts {:intent "Card"
                                             :selector {:web {:css "section.quoted-posts > article.post"}}
                                             :cardinality :many}}})
   "card.edn" (pr-str {:intent "Card"
                       :elements {:byAbs {:bindings {:web {:xpath "//span[@class='author']"}}}
                                  :byPos {:bindings {:web {:xpath "(//span[@class='author'])[1]"}}}
                                  :byUp  {:bindings {:web {:xpath "../h2"}}}
                                  :byCss {:bindings {:web {:css "span.author"}}}}})})

(defn- find-stepdef [text]
  (first (filter #(re-matches (:pattern %) text) (registry/all-stepdefs))))

(defn- invoke!
  "Run builtin step `text` against the live `browser`; the throwable or nil."
  [browser text]
  (let [ctx (cap/assoc-capability {} :web browser :ephemeral :alice)
        stepdef (find-stepdef text)
        _ (when-not stepdef (throw (ex-info (str "no builtin stepdef for " text) {})))
        matcher (doto (re-matcher (:pattern stepdef) text) (.matches))
        raw (mapv #(.group matcher %) (range 1 (inc (.groupCount matcher))))
        kinds (bind/default-slot-kinds (:metadata stepdef) (count raw))
        captures (:ok (bindings/normalize-captures raw kinds ctx))
        args (if (= (:arity stepdef) (inc (count captures))) (into [ctx] captures) captures)]
    (binding [step/*identity-outcomes* (atom [])
              shiftlefter.stepdefs.browser/*retry-timeout-ms* 800]
      (try (apply (:fn stepdef) args) nil (catch Exception e e)))))

(defn- passes? [browser text]
  (let [t (invoke! browser text)]
    (is (nil? t) (str text " — " (some-> t ex-message)))))

(defn- mean-ms [browser text n]
  (let [t0 (System/nanoTime)]
    (dotimes [_ n] (invoke! browser text))
    (/ (- (System/nanoTime) t0) 1e6 n)))

(defn- check [browser label]
  (let [dir (fs/create-temp-dir {:prefix "scoped-xpath-e2e-"})]
    (try
      (registry/clear-registry!)
      (require 'shiftlefter.stepdefs.browser :reload)
      (doseq [[f src] glossary] (spit (str (fs/file dir f)) src))
      (intent-state/reload-intents! (str dir))
      (testing "absolute //x: only the instance's own author"
        (passes? browser ":alice should see Feed.posts[2].byAbs with text 'carol'"))
      (testing "document-positional (//x)[1]: the document's first author is post 1's, so post 2 has none"
        (passes? browser ":alice should see Feed.posts[1].byPos with text 'alice'")
        (passes? browser ":alice should not see Feed.posts[2].byPos"))
      (testing "upward ../x: the section heading is outside the post"
        (passes? browser ":alice should not see Feed.posts[2].byUp"))
      (when (= "1" (System/getenv "SL_XPATH_TIMING"))
        (let [n 20
              xp (mean-ms browser ":alice should see Feed.posts[2].byAbs" n)
              cs (mean-ms browser ":alice should see Feed.posts[2].byCss" n)]
          (println (format "scoped-xpath timing (%s, mean of %d step runs): XPath through the in-scope filter %.1f ms; CSS twin on the native path %.1f ms"
                           label n xp cs))))
      (finally
        (intent-state/clear-intents!)
        (fs/delete-tree dir)))))

(deftest ^:e2e scoped-xpath-stays-in-scope-etaoin
  (if-not h/live?
    (is true "skipped — SHIFTLEFTER_LIVE_WEBDRIVER not set")
    (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [:playground] :path "/playground/nesting"}
                    (fn [{:keys [browser]}] (check browser "WebDriver")))))

(deftest ^:e2e scoped-xpath-stays-in-scope-playwright
  (doseq [members [:current :found]]
    (if-not h/live-playwright?
      (is true "skipped — SHIFTLEFTER_LIVE_PLAYWRIGHT not set")
      (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [:playground] :path "/playground/nesting"
                       :adapter :playwright :members members}
                      (fn [{:keys [browser]}] (check browser (str "Playwright " (name members))))))))
