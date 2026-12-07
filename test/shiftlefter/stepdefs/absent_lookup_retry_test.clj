(ns shiftlefter.stepdefs.absent-lookup-retry-test
  "sl-k22l, the routed-stub twin of the live matrix: the step bodies against
   a stub browser whose answers are scripted.

   - A SCOPED absence (`:intent/element-not-found`, `:intent/empty-collection`,
     `:intent/root-not-found`) inside a verify or await frame is a not-yet: the
     frame polls and passes when the next attempt finds the element; at the
     deadline it is an assertion-class poll timeout. `:intent/ambiguous-*`
     stays a hard throw. `should not see` passes on each absence and still
     throws on ambiguity.
   - The adapter's own 'no such element' at the deadline is assertion-class
     too (the Etaoin typed-frame gap the matrix measured).
   - The per-op deadline (`bp/*op-timeout-ms*`, Tower pin 2) reaches the
     adapter call inside every oracle attempt — bound to the REMAINING step
     budget, floored — whether the step runs on this thread, in a future, or
     on a raw Thread (the binding is made inside the step, never conveyed
     from outside); an action's one attempt sees the resolved deadline; a
     bare adapter call sees nil.
   - The absence predicates on the boundary shapes both adapters emit."
  (:require [babashka.fs :as fs]
            [clojure.test :refer [deftest is testing use-fixtures]]
            [clojure.string :as str]
            [shiftlefter.browser.errors :as browser-errors]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.capabilities.ctx :as cap]
            [shiftlefter.intent.state :as intent-state]
            [shiftlefter.step :as step]
            [shiftlefter.stepdefs.browser]
            [shiftlefter.stepengine.bind :as bind]
            [shiftlefter.stepengine.bindings :as bindings]
            [shiftlefter.stepengine.registry :as registry]))

;; -----------------------------------------------------------------------------
;; Fixtures: a plain intent, a collection-owning one, a rooted one
;; -----------------------------------------------------------------------------

(def ^:private glossary
  {"els.edn"    (pr-str {:intent "Els"
                         :elements {:thing {:bindings {:web {:css "#thing"}}}}})
   "scoped.edn" (pr-str {:intent "Scoped"
                         :elements {:thing {:bindings {:web {:css "#thing"}}}}
                         :collections {:items {:intent "Item" :selector {:web {:css ".item"}} :cardinality :many}}})
   "item.edn"   (pr-str {:intent "Item" :elements {:title {:bindings {:web {:css ".title"}}}}})
   "single.edn" (pr-str {:intent "Single"
                         :collections {:only {:intent "Item" :selector {:web {:css ".only"}} :cardinality :one}}})
   "rooted.edn" (pr-str {:intent "Rooted"
                         :root {:web {:css "#root"}}
                         :elements {:thing {:bindings {:web {:css ".thing"}}}}})})

(use-fixtures :each
  (fn [f]
    (let [dir (fs/create-temp-dir {:prefix "absent-retry-"})]
      (registry/clear-registry!)
      (require 'shiftlefter.stepdefs.browser :reload)
      (doseq [[name content] glossary] (spit (str (fs/file dir name)) content))
      (intent-state/reload-intents! (str dir))
      (try (f)
           (finally
             (intent-state/clear-intents!)
             (fs/delete-tree dir))))))

(defn- no-such-element []
  (ex-info "no such element: #thing" {:response {:value {:error "no such element"}}}))

(defn- stub
  "A browser whose query answers are scripted per selector: `:matches` maps a
   CSS string to a VECTOR of answers, one per query-all call (the last one
   repeats) — each answer a vector of fake elements. Unscripted selectors
   match one element. `:plain-present?` false makes the bare `{:q}` ops throw
   no-such-element. Every call is recorded with the `bp/*op-timeout-ms*` it
   saw."
  [calls {:keys [matches plain-present?] :or {matches {} plain-present? true}}]
  (let [scripts (atom (into {} (map (fn [[k v]] [k (vec v)]) matches)))
        answer! (fn [sel]
                  (if-let [[h & t] (get @scripts sel)]
                    (do (when (seq t) (swap! scripts assoc sel (vec t))) h)
                    [{:el :one}]))
        see! (fn [op loc] (swap! calls conj {:op op :loc loc :timeout bp/*op-timeout-ms*}))
        present! (fn [] (when-not plain-present? (throw (no-such-element))))]
    #_{:clj-kondo/ignore [:missing-protocol-method]}
    (reify bp/IBrowser
      (click! [this loc] (see! :click! loc) (present!) this)
      (fill! [this loc _text] (see! :fill! loc) (present!) this)
      (get-text [_ loc] (see! :get-text loc) (present!) "hello")
      (get-value [_ loc] (see! :get-value loc) (present!) "v")
      (get-attribute [_ loc _a] (see! :get-attribute loc) (present!) "a")
      (visible? [_ loc] (see! :visible? loc) plain-present?)
      (enabled? [_ loc] (see! :enabled? loc) (present!) true)
      (element-count [_ loc] (see! :element-count loc) (if plain-present? 1 0))
      (query-all [_ _scope loc] (see! :query-all loc) (answer! (get-in loc [:q :css])))
      (query-all-pruned [_ _scope loc _b] (see! :query-all-pruned loc) (answer! (get-in loc [:q :css]))))))

(defn- find-stepdef [text]
  (first (filter #(re-matches (:pattern %) text) (registry/all-stepdefs))))

(defn- step-fn
  "The builtin step `text` as a zero-arg fn over a ctx holding `browser`."
  [browser text]
  (let [ctx (cap/assoc-capability {} :web browser :ephemeral :alice)
        stepdef (find-stepdef text)
        _ (when-not stepdef (throw (ex-info (str "no builtin stepdef for " text) {:text text})))
        matcher (doto (re-matcher (:pattern stepdef) text) (.matches))
        raw (mapv #(.group matcher %) (range 1 (inc (.groupCount matcher))))
        kinds (bind/default-slot-kinds (:metadata stepdef) (count raw))
        captures (:ok (bindings/normalize-captures raw kinds ctx))
        args (if (= (:arity stepdef) (inc (count captures))) (into [ctx] captures) captures)]
    (fn [] (apply (:fn stepdef) args))))

(defn- invoke
  "Run `text` against a stub from `opts` under a short deadline. Returns
   {:calls [...] :thrown e-or-nil}."
  [text opts]
  (let [calls (atom [])
        browser (stub calls opts)
        f (step-fn browser text)
        thrown (binding [step/*identity-outcomes* (atom [])
                         shiftlefter.stepdefs.browser/*retry-timeout-ms* (or (:timeout-ms opts) 400)
                         shiftlefter.stepdefs.browser/*wait-timeout-ms* (or (:timeout-ms opts) 400)]
                 (try (f) nil (catch Exception e e)))]
    {:calls @calls :thrown thrown}))

(defn- last-error-type [e]
  (let [d (ex-data e)]
    (or (some-> (:last-error d) :message
                (as-> m (cond (re-find #"matched no elements" m) :intent/element-not-found
                              (re-find #"matched no instances" m) :intent/empty-collection
                              (re-find #"root matched no element" m) :intent/root-not-found
                              (re-find #"no such element" m) :no-such-element)))
        (:type d))))

;; -----------------------------------------------------------------------------
;; Part 2: scoped absences poll inside verify and await frames
;; -----------------------------------------------------------------------------

(def ^:private scoped-shapes
  "ref → the stub script that makes the FIRST attempt a scoped absence and the
   SECOND find the element."
  {"Scoped.thing"          {:matches {"#thing" [[] [{:el :e}]]}}          ; element-not-found at a boundary
   "Scoped.items[1].title" {:matches {".item" [[{:el :card}]] ".title" [[] [{:el :t}]]}} ; inside a present instance
   "Scoped.items.title"    {:matches {".item" [[] [{:el :card}]]}}        ; empty-collection, then one instance
   "Rooted.thing"          {:matches {"#root" [[] [{:el :r}]]}}})          ; root-not-found, then rooted

(def ^:private frames
  [[":alice should see R" :visible?]
   [":alice should see R with text 'hell'" :get-text]
   [":alice should see R with value 'v'" :get-value]
   [":alice should see R with attribute 'id' equal to 'a'" :get-attribute]
   [":alice should see R matching /hel/" :get-text]
   [":alice should see 1 R elements" nil]
   [":alice waits for R" :visible?]
   [":alice waits for R to show 'hell'" :get-text]
   [":alice waits for 1 R" nil]])

(deftest scoped-absence-is-a-not-yet-the-frame-polls-through
  (doseq [[ref script] scoped-shapes
          [template read-op] frames]
    (let [text (str/replace template "R" ref)
          {:keys [calls thrown]} (invoke text script)]
      (testing text
        (is (nil? thrown) (some-> thrown ex-message))
        (is (>= (count (filter #(#{:query-all :query-all-pruned} (:op %)) calls)) 2)
            "it looked at least twice: the first absence was retried")
        (when read-op
          (is (some #(= read-op (:op %)) calls) (str "the read happened once the element was there: " (mapv :op calls))))))))

(deftest scoped-absence-at-the-deadline-is-an-assertion-class-poll-timeout
  (doseq [[ref expected-type] [["Scoped.thing" :intent/element-not-found]
                               ["Scoped.items.title" :intent/empty-collection]
                               ["Rooted.thing" :intent/root-not-found]]
          template [":alice should see R" ":alice should see R with text 'x'" ":alice waits for R"]]
    (let [text (str/replace template "R" ref)
          never {:matches {"#thing" [[]] ".item" [[]] "#root" [[]]}}
          {:keys [thrown]} (invoke text (assoc never :timeout-ms 300))
          d (ex-data thrown)]
      (testing text
        (is (= :step/poll-timeout (:type d)) (some-> thrown ex-message))
        (is (= :assertion (:error/class d)) "a verdict, not a harness error")
        (is (>= (get-in d [:poll-counts :attempts]) 2) "it polled")
        (is (= expected-type (last-error-type thrown)))))))

(deftest ambiguity-stays-a-hard-throw-everywhere
  (let [two {:matches {".item" [[{:el :a} {:el :b}]]}}]
    (doseq [template [":alice should see R" ":alice should see R with text 'x'" ":alice waits for R"
                      ":alice should see 1 R elements" ":alice should not see R"]]
      (let [text (str/replace template "R" "Scoped.items.title")
            {:keys [calls thrown]} (invoke text two)]
        (testing text
          (is (some? thrown))
          (is (not= :step/poll-timeout (:type (ex-data thrown))) "never polled")
          (is (= :intent/ambiguous-collection (-> thrown ex-data :errors first :type)))
          (is (= 1 (count (filter #(#{:query-all :query-all-pruned} (:op %)) calls))) "looked exactly once"))))))

(deftest an-ambiguous-root-or-one-collection-is-a-hard-throw-never-waited-out
  ;; sl-xcrv (Chair 11-25, superseding sl-ynav): a :root or a :cardinality
  ;; :one collection that finds two is a reference error at once, never the
  ;; first, never polled.
  (doseq [[ref two expected] [["Rooted.thing" {:matches {"#root" [[{:el :a} {:el :b}]]}} :intent/ambiguous-root]
                              ["Single.only.title" {:matches {".only" [[{:el :a} {:el :b}]]}} :intent/ambiguous-collection]]
          template [":alice should see R" ":alice should see R with text 'x'" ":alice waits for R"
                    ":alice should see 1 R elements" ":alice should not see R"]]
    (let [text (str/replace template "R" ref)
          {:keys [calls thrown]} (invoke text two)]
      (testing text
        (is (some? thrown))
        (is (not= :step/poll-timeout (:type (ex-data thrown))) "never polled")
        (is (= expected (-> thrown ex-data :errors first :type)))
        (is (= 1 (count (filter #(#{:query-all :query-all-pruned} (:op %)) calls))) "looked exactly once")))))

(deftest should-not-see-passes-on-every-absence
  (doseq [[ref script] {"Scoped.thing" {:matches {"#thing" [[]]}}
                        "Scoped.items[1].title" {:matches {".item" [[{:el :card}]] ".title" [[]]}}
                        "Scoped.items.title" {:matches {".item" [[]]}}
                        "Scoped.items[3].title" {:matches {".item" [[{:el :card}]]}}
                        "Rooted.thing" {:matches {"#root" [[]]}}
                        "Els.thing" {:plain-present? false}}]
    (let [{:keys [calls thrown]} (invoke (str ":alice should not see " ref) script)]
      (testing ref
        (is (nil? thrown) (some-> thrown ex-message))
        (if (= "Els.thing" ref)
          (is (= 1 (count (filter #(= :visible? (:op %)) calls)))
              "a plain {:q} resolves without the browser; absence is one visibility read answering false")
          (is (not-any? #(= :visible? (:op %)) calls)
              "the resolver already said absent: nothing to look at, no visibility read"))))))

(deftest should-not-see-still-fails-at-once-on-a-present-element
  (let [{:keys [thrown]} (invoke ":alice should not see Scoped.thing" {})
        d (ex-data thrown)]
    (is (= :browser/assertion-failed (:type d)))
    (is (= :assertion (:error/class d)))
    (is (nil? (:poll-counts d)) "never polled")))

;; -----------------------------------------------------------------------------
;; Part 3b: the adapter's absence at the deadline is a verdict on both backends
;; -----------------------------------------------------------------------------

(deftest plain-absence-at-the-deadline-is-an-assertion-class-poll-timeout
  (doseq [template [":alice should see R with text 'x'" ":alice should see R with value 'x'"
                    ":alice should see R with attribute 'id' equal to 'x'" ":alice waits for R to show 'x'"]]
    (let [text (str/replace template "R" "Els.thing")
          {:keys [thrown]} (invoke text {:plain-present? false :timeout-ms 300})
          d (ex-data thrown)]
      (testing text
        (is (= :step/poll-timeout (:type d)))
        (is (= :assertion (:error/class d)) "the typed frame lands as FAILED like the visible frame")
        (is (= :no-such-element (last-error-type thrown)))))))

(deftest an-action-on-an-absent-element-is-not-an-assertion
  (doseq [text [":alice clicks Els.thing" ":alice fills Els.thing with 'x'"]]
    (let [{:keys [calls thrown]} (invoke text {:plain-present? false})
          d (ex-data thrown)]
      (testing text
        (is (some? thrown))
        (is (not= :step/poll-timeout (:type d)) "one attempt")
        (is (nil? (:error/class d)) "unclassified, as today")
        (is (= 1 (count (filter #(#{:click! :fill!} (:op %)) calls))))))))

;; -----------------------------------------------------------------------------
;; Pin 2: the per-op deadline reaches the adapter on every path
;; -----------------------------------------------------------------------------

(defn- timeouts-seen [calls op] (mapv :timeout (filter #(= op (:op %)) calls)))

(deftest oracle-attempts-carry-the-remaining-budget-floored
  (let [{:keys [calls]} (invoke ":alice should see Els.thing with text 'x'" {:plain-present? false :timeout-ms 600})
        seen (timeouts-seen calls :get-text)]
    (is (>= (count seen) 3) "several attempts")
    (is (every? some? seen) "every attempt saw a bound per-op budget")
    (is (<= (first seen) 600) "the first attempt gets at most the whole deadline")
    (is (every? #(>= % 250) seen) "never below the floor")
    (is (apply >= (take-while #(> % 250) seen)) "and it shrinks as the deadline nears")))

(deftest the-binding-is-made-inside-the-step-not-conveyed-from-outside
  (let [run-on (fn [runner]
                 (let [calls (atom [])
                       browser (stub calls {:plain-present? false})
                       f (step-fn browser ":alice should see Els.thing with text 'x'")
                       body (fn [] (binding [step/*identity-outcomes* (atom [])
                                             shiftlefter.stepdefs.browser/*retry-timeout-ms* 300]
                                     (try (f) (catch Exception _ nil))))]
                   (runner body)
                   (timeouts-seen @calls :get-text)))]
    (testing "this thread"
      (is (every? some? (run-on (fn [body] (body))))))
    (testing "a future (bindings conveyed by Clojure, and re-made inside anyway)"
      (is (every? some? (run-on (fn [body] @(future (body)))))))
    (testing "a raw Thread — no conveyance at all; the step still binds it on its own thread"
      (is (every? some? (run-on (fn [body]
                                  (let [t (Thread. ^Runnable body)]
                                    (.start t) (.join t)))))))))

(deftest an-action-sees-the-resolved-deadline-once
  (let [{:keys [calls]} (invoke ":alice clicks Els.thing" {:timeout-ms 777})]
    (is (= [777] (timeouts-seen calls :click!)) "the override rung, exactly once")))

(deftest an-action-without-an-override-sees-the-verify-default
  (let [calls (atom [])
        browser (stub calls {})
        f (step-fn browser ":alice fills Els.thing with 'x'")]
    (binding [step/*identity-outcomes* (atom [])]
      (f))
    (is (= [3000] (timeouts-seen @calls :fill!)) "verify-class bottom rung")))

(deftest a-bare-adapter-call-sees-nothing
  (let [calls (atom [])
        browser (stub calls {})]
    (bp/get-text browser {:q {:css "#thing"}})
    (is (= [nil] (timeouts-seen @calls :get-text)) "the REPL and bare calls keep the adapter default")))

(deftest the-kernel-binds-remaining-ms-around-each-attempt
  (let [seen (atom [])
        t0 (System/currentTimeMillis)]
    (try (step/poll-until {} (fn [] (swap! seen conj step/*remaining-ms*) nil)
                          {:deadline-ms 250 :interval-ms 40})
         (catch Exception _ nil))
    (is (nil? step/*remaining-ms*) "unbound outside the poll")
    (is (>= (count @seen) 3))
    (is (every? #(and (some? %) (<= 0 % 250)) @seen) (pr-str @seen))
    (is (apply >= @seen) "monotone non-increasing across attempts")
    (is (< (- (System/currentTimeMillis) t0) 2000))))

;; -----------------------------------------------------------------------------
;; The predicates
;; -----------------------------------------------------------------------------

(deftest absence-predicates
  (let [pw-timeout (ex-info "get-text {:css \"#x\"} — TimeoutError: Timeout 1200ms exceeded."
                            {:type :playwright/error :class "com.microsoft.playwright.TimeoutError" :boundary true})
        pw-other (ex-info "click! — PlaywrightException: boom"
                          {:type :playwright/error :class "com.microsoft.playwright.PlaywrightException" :boundary true})
        etaoin-absent (ex-info "no such element" {:type :etaoin/http-error :response {:value {:error "no such element"}}})
        pw-absent (ex-info "no such element" {:type :browser/no-such-element :response {:value {:error "no such element"}}})
        stale (ex-info "stale" {:type :etaoin/http-error :response {:value {:error "stale element reference"}}})]
    (is (browser-errors/playwright-timeout? pw-timeout))
    (is (not (browser-errors/playwright-timeout? pw-other)))
    (is (browser-errors/absent-element-error? pw-timeout))
    (is (browser-errors/absent-element-error? etaoin-absent))
    (is (browser-errors/absent-element-error? pw-absent))
    (is (not (browser-errors/absent-element-error? stale)) "DOM in flux is not absence")
    (is (not (browser-errors/absent-element-error? pw-other)))))

;; -----------------------------------------------------------------------------
;; sl-lyxx: counting what is absent is zero
;; -----------------------------------------------------------------------------

(def ^:private absent-containers
  "Each ref's container is absent, the way `should not see` reads absence."
  {"Rooted.thing" {:matches {"#root" [[]]}}                      ; root not found
   "Scoped.items[3].title" {:matches {".item" [[{:el :card}]]}}  ; an index past the instances
   "Scoped.items.title" {:matches {".item" [[]]}}                ; an empty parent collection
   "Scoped.items[1].title" {:matches {".item" [[{:el :card}]] ".title" [[]]}}})

(deftest should-see-zero-passes-when-the-container-is-absent
  ;; Warden A41: `should see 0 Feed.post elements` timed out FAILED on a page
  ;; where Feed's root is not rendered, while `should not see Feed.post`
  ;; passed on the same page.
  (doseq [[ref script] absent-containers
          template [":alice should see 0 R elements" ":alice waits for 0 R"]]
    (let [text (str/replace template "R" ref)
          {:keys [calls thrown]} (invoke text (assoc script :timeout-ms 300))]
      (testing text
        (is (nil? thrown) (some-> thrown ex-message))
        (is (= 1 (count (filter #(#{:query-all :query-all-pruned} (:op %))
                                (filter #(= (get-in (:loc %) [:q :css]) (if (= ref "Rooted.thing") "#root" ".item")) calls))))
            "passed on the first look, no polling")))))

(deftest a-nonzero-count-of-an-absent-container-fails-as-found-zero
  (let [{:keys [thrown]} (invoke ":alice should see 2 Rooted.thing elements" {:matches {"#root" [[]]} :timeout-ms 300})
        d (ex-data thrown)]
    (is (= :step/poll-timeout (:type d)))
    (is (= :assertion (:error/class d)))
    (is (re-find #"Expected 2 elements but found 0" (str (get-in d [:last-error :message]))))))

(deftest a-reference-error-in-a-count-stays-loud
  (testing "a zero index names no member: never absence"
    (let [{:keys [thrown]} (invoke ":alice should see 0 Scoped.items[0].title elements" {})]
      (is (some? thrown))
      (is (not= :step/poll-timeout (:type (ex-data thrown))) "not polled as a not-yet"))))
