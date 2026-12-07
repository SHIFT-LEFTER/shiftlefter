(ns shiftlefter.stepdefs.stale-member-retry-test
  "sl-g42r, no browser: what the step layer does when a member that was
   FOUND has gone stale (its node left the page) by the time it is used.
   The step bodies run against a stub browser whose failures are scripted.

   - An ACTION (click, fill, drag) finds the member again and acts ONCE
     more (Chair ruling 11-16). Exactly once: stale a second time, the step
     fails with the stale error. Any other error, `no such element`
     included, is one attempt as before. The retry leaves the step's
     reference in `step/*stale-retries*`, which the step loop lifts onto
     the step record as `:stale-retry`.
   - A VERIFY step polls through it like any DOM-in-flux error.
   - `should not see`, which is not polled, looks again on staleness alone.
   - Both error shapes: the Playwright adapter's `:browser/stale-member` and
     the WebDriver answer `stale element reference`.

   The live half (the staleness table on both backends) is
   webdriver.stale-member-e2e-test."
  (:require [babashka.fs :as fs]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing use-fixtures]]
            [shiftlefter.browser.errors :as browser-errors]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.capabilities.ctx :as cap]
            [shiftlefter.intent.state :as intent-state]
            [shiftlefter.step :as step]
            [shiftlefter.stepdefs.browser]
            [shiftlefter.stepengine.bind :as bind]
            [shiftlefter.stepengine.bindings :as bindings]
            [shiftlefter.stepengine.exec :as exec]
            [shiftlefter.stepengine.registry :as registry]))

(def ^:private glossary
  {"els.edn"    (pr-str {:intent "Els"
                         :elements {:thing {:bindings {:web {:css "#thing"}}}}})
   "scoped.edn" (pr-str {:intent "Scoped"
                         :collections {:items {:intent "Item" :selector {:web {:css ".item"}} :cardinality :many}}})
   "item.edn"   (pr-str {:intent "Item" :elements {:title {:bindings {:web {:css ".title"}}}}})})

(use-fixtures :each
  (fn [f]
    (let [dir (fs/create-temp-dir {:prefix "stale-retry-"})]
      (registry/clear-registry!)
      (require 'shiftlefter.stepdefs.browser :reload)
      (doseq [[name content] glossary] (spit (str (fs/file dir name)) content))
      (intent-state/reload-intents! (str dir))
      (try (f)
           (finally
             (intent-state/clear-intents!)
             (fs/delete-tree dir))))))

(def ^:private member "Scoped.items[1].title")

(defn- playwright-stale [] (browser-errors/stale-member :click! {:el :t}))

(defn- webdriver-stale []
  (browser-errors/driver-failure
   (ex-info "throw+" {:type :etaoin/http-error
                      :response {:value {:error "stale element reference"
                                         :message "stale element reference: stale element not found"}}})
   :click! {:el :t}))

(defn- no-such-element []
  (ex-info "no such element: .title" {:response {:value {:error "no such element"}}}))

(defn- stub
  "A browser that finds one element for every query and whose ops fail as
   scripted: `failures` maps an op to a vector of exceptions, thrown one per
   call, in order; once they are used up the op answers normally. Every
   call is recorded."
  [calls failures {:keys [visible] :or {visible false}}]
  (let [left (atom failures)
        run! (fn [op answer]
               (swap! calls conj op)
               (if-let [[e & more] (seq (get @left op))]
                 (do (swap! left assoc op (vec more)) (throw e))
                 answer))]
    #_{:clj-kondo/ignore [:missing-protocol-method]}
    (reify bp/IBrowser
      (click! [this _] (run! :click! this))
      (fill! [this _ _] (run! :fill! this))
      (drag-to! [this _ _] (run! :drag-to! this))
      (get-text [_ _] (run! :get-text "hello"))
      (visible? [_ _] (run! :visible? visible))
      (query-all [_ _ _] (run! :query-all [{:el :t}]))
      (query-all-pruned [_ _ _ _] (run! :query-all-pruned [{:el :card}])))))

(defn- step-fn [browser text]
  (let [ctx (cap/assoc-capability {} :web browser :ephemeral :alice)
        stepdef (first (filter #(re-matches (:pattern %) text) (registry/all-stepdefs)))
        _ (when-not stepdef (throw (ex-info (str "no builtin stepdef for " text) {:text text})))
        matcher (doto (re-matcher (:pattern stepdef) text) (.matches))
        raw (mapv #(.group matcher %) (range 1 (inc (.groupCount matcher))))
        kinds (bind/default-slot-kinds (:metadata stepdef) (count raw))
        captures (:ok (bindings/normalize-captures raw kinds ctx))
        args (if (= (:arity stepdef) (inc (count captures))) (into [ctx] captures) captures)]
    (fn [] (apply (:fn stepdef) args))))

(defn- invoke
  "Run step `text` on a stub with `failures`. → {:calls [op…] :thrown e
   :retried [refs]}"
  ([text failures] (invoke text failures {}))
  ([text failures opts]
   (let [calls (atom [])
         retried (atom [])
         f (step-fn (stub calls failures opts) text)
         thrown (binding [step/*identity-outcomes* (atom [])
                          step/*stale-retries* retried
                          shiftlefter.stepdefs.browser/*retry-timeout-ms* 400]
                  (try (f) nil (catch Exception e e)))]
     {:calls @calls :thrown thrown :retried @retried})))

(defn- times [op calls] (count (filter #{op} calls)))

;; -----------------------------------------------------------------------------
;; Actions: found again, acted on once more — exactly once
;; -----------------------------------------------------------------------------

(def ^:private actions
  [[(str ":alice clicks " member) :click! member]
   [(str ":alice fills " member " with 'x'") :fill! member]
   [(str ":alice drags Els.thing to " member) :drag-to! (str "Els.thing to " member)]])

(deftest a-stale-member-is-found-again-and-the-action-made-once-more
  (doseq [[text op ref] actions
          [backend stale] [["Playwright" playwright-stale] ["WebDriver" webdriver-stale]]]
    (testing (str text " — " backend)
      (let [one-find (times :query-all-pruned (:calls (invoke text {})))
            {:keys [calls thrown retried]} (invoke text {op [(stale)]})]
        (is (nil? thrown) (some-> thrown ex-message))
        (is (= 2 (times op calls)) "the action was asked twice: once refused as stale, once made")
        (is (= (* 2 one-find) (times :query-all-pruned calls)) "the member was FOUND again, not reused")
        (is (= [ref] retried) "the step carries the mark")))))

(deftest stale-a-second-time-is-the-end-exactly-one-retry
  (doseq [[text op _] actions
          [backend stale] [["Playwright" playwright-stale] ["WebDriver" webdriver-stale]]]
    (testing (str text " — " backend)
      (let [{:keys [calls thrown retried]} (invoke text {op [(stale) (stale) (stale)]})]
        (is (browser-errors/stale-member-error? thrown) "the step fails with the stale error itself")
        (is (= 2 (times op calls)) "two attempts, never a third")
        (is (= 1 (count retried)))
        (when (= :click! op)
          (is (str/includes? (ex-message thrown) member) "and the error names the step's reference"))))))

(deftest staleness-reported-by-the-find-itself-earns-the-same-one-retry
  ;; the hop can report it too: the scope's node left the page between hops
  (testing "stale during the find, once: found again from the top, acted on once"
    (let [{:keys [calls thrown retried]} (invoke (str ":alice clicks " member)
                                                 {:query-all-pruned [(playwright-stale)]})]
      (is (nil? thrown) (some-> thrown ex-message))
      (is (= 1 (times :click! calls)))
      (is (= [member] retried))))
  (testing "stale during the find, then stale at the action: the end"
    (let [{:keys [calls thrown]} (invoke (str ":alice clicks " member)
                                         {:query-all-pruned [(playwright-stale)]
                                          :click! [(playwright-stale)]})]
      (is (browser-errors/stale-member-error? thrown))
      (is (= 1 (times :click! calls))))))

(deftest every-other-error-is-one-attempt-as-before
  (doseq [[text op _] actions
          [label e] [["no such element" (no-such-element)]
                     ["some other failure" (ex-info "element click intercepted" {:type :boom})]]]
    (testing (str text " — " label)
      (let [{:keys [calls thrown retried]} (invoke text {op [e]})]
        (is (some? thrown))
        (is (= 1 (times op calls)) "an action never polls; only staleness earns the one retry")
        (is (= [] retried))))))

(deftest an-action-that-is-not-stale-is-untouched
  (let [{:keys [calls thrown retried]} (invoke (str ":alice clicks " member) {})]
    (is (nil? thrown))
    (is (= 1 (times :click! calls)))
    (is (= [] retried))))

;; -----------------------------------------------------------------------------
;; Reads
;; -----------------------------------------------------------------------------

(deftest a-verify-step-polls-through-a-stale-member
  (doseq [[backend stale] [["Playwright" playwright-stale] ["WebDriver" webdriver-stale]]]
    (testing backend
      (let [{:keys [calls thrown retried]} (invoke (str ":alice should see " member " with text 'hell'")
                                                   {:get-text [(stale) (stale)]})]
        (is (nil? thrown) (some-> thrown ex-message))
        (is (= 3 (times :get-text calls)) "looked again until the page answered")
        (is (<= 3 (times :query-all-pruned calls)) "each look found the member afresh")
        (is (= [] retried) "the mark is for actions: a verify step's looks are its poll counts")))))

(deftest should-not-see-looks-again-on-staleness-alone
  (testing "stale, then the page answers 'not visible': passes"
    (let [{:keys [calls thrown]} (invoke (str ":alice should not see " member)
                                         {:visible? [(playwright-stale)]})]
      (is (nil? thrown) (some-> thrown ex-message))
      (is (= 2 (times :visible? calls)))))
  (testing "stale, then the page answers 'visible': the step fails on what the page shows now"
    (let [{:keys [thrown]} (invoke (str ":alice should not see " member)
                                   {:visible? [(webdriver-stale)]} {:visible true})]
      (is (= :browser/assertion-failed (:type (ex-data thrown))))))
  (testing "not stale: one look, no poll"
    (let [{:keys [calls thrown]} (invoke (str ":alice should not see " member) {})]
      (is (nil? thrown))
      (is (= 1 (times :visible? calls))))))

;; -----------------------------------------------------------------------------
;; The mark reaches the step record
;; -----------------------------------------------------------------------------

(deftest the-step-loop-lifts-the-mark-onto-the-step-record
  (let [run (fn [f] (exec/invoke-step {:fn f :arity 0} []
                                      {:step {:step/id (java.util.UUID/randomUUID) :step/text "s"} :scenario {}}))]
    (testing "an action that retried: :stale-retry, the references"
      (is (= ["Feed.post[2]"] (:stale-retry (run (fn [] (step/record-stale-retry! "Feed.post[2]") nil))))))
    (testing "every other step: no key"
      (is (not (contains? (run (fn [] nil)) :stale-retry))))))
