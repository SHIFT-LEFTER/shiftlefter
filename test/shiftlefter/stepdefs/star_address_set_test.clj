(ns shiftlefter.stepdefs.star-address-set-test
  "sl-3hdd / sl-ww3a: a `[*]` address is a SET — every match of the rest of
   the address in every instance, flattened in page order — and the three
   kinds of step read that set by one rule each:

   1. the count frames (`should see N … elements`, `waits for N …`) count it;
   2. `should not see` passes when no member is visible (empty passes) and
      names how many are when one is;
   3. every other element step needs one element: a `[*]` address is a loud
      `:browser/target-cardinality` error at once, never polled.

   The page is Fable's pass-3 shape (A02/A03): three posts holding 1, 0 and 1
   badges, one author each. The stub answers by SCOPE, so instances differ."
  (:require [babashka.fs :as fs]
            [clojure.test :refer [deftest is testing use-fixtures]]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.capabilities.ctx :as cap]
            [shiftlefter.intent.state :as intent-state]
            [shiftlefter.step :as step]
            [shiftlefter.stepdefs.browser]
            [shiftlefter.stepengine.bind :as bind]
            [shiftlefter.stepengine.bindings :as bindings]
            [shiftlefter.stepengine.registry :as registry]))

(def ^:private glossary
  {"feed.edn" (pr-str {:intent "Feed"
                       :collections {:post {:intent "Post" :selector {:web {:css ".post"}}
                                            :cardinality :many}}})
   "post.edn" (pr-str {:intent "Post"
                       :elements {:badge  {:bindings {:web {:css ".badge"}}}
                                  :author {:bindings {:web {:css ".author"}}}}})})

(use-fixtures :each
  (fn [f]
    (let [dir (fs/create-temp-dir {:prefix "star-set-"})]
      (registry/clear-registry!)
      (require 'shiftlefter.stepdefs.browser :reload)
      (doseq [[name content] glossary] (spit (str (fs/file dir name)) content))
      (intent-state/reload-intents! (str dir))
      (try (f)
           (finally
             (intent-state/clear-intents!)
             (fs/delete-tree dir))))))

(def ^:private page-1-0-1
  "scope → css → matches: posts p1 p2 p3; badges in p1 and p3; one author each."
  {:document {".post" [{:el :p1} {:el :p2} {:el :p3}]}
   {:el :p1} {".badge" [{:el :b1}] ".author" [{:el :a1}]}
   {:el :p2} {".author" [{:el :a2}]}
   {:el :p3} {".badge" [{:el :b3}] ".author" [{:el :a3}]}})

(defn- stub
  "Answers query-all by scope and selector from `page`; `visible` is the set
   of elements `visible?` says yes to. Records every op."
  [calls page visible]
  (let [answer (fn [scope loc] (get-in page [(or scope :document) (get-in loc [:q :css])] []))
        see! (fn [op loc] (swap! calls conj {:op op :loc loc}))]
    #_{:clj-kondo/ignore [:missing-protocol-method]}
    (reify bp/IBrowser
      (visible? [_ loc] (see! :visible? loc) (contains? visible loc))
      (click! [this loc] (see! :click! loc) this)
      (element-count [_ loc] (see! :element-count loc) 0)
      (query-all [_ scope loc] (see! :query-all loc) (answer scope loc))
      (query-all-pruned [_ scope loc _b] (see! :query-all-pruned loc) (answer scope loc)))))

(defn- find-stepdef [text]
  (first (filter #(re-matches (:pattern %) text) (registry/all-stepdefs))))

(defn- run
  "Run builtin step `text` over `page` with `visible`. Returns {:calls :thrown}."
  ([text] (run text page-1-0-1 #{{:el :b1} {:el :b3} {:el :a1} {:el :a2} {:el :a3}}))
  ([text page visible]
   (let [calls (atom [])
         ctx (cap/assoc-capability {} :web (stub calls page visible) :ephemeral :alice)
         stepdef (or (find-stepdef text) (throw (ex-info (str "no stepdef: " text) {})))
         matcher (doto (re-matcher (:pattern stepdef) text) (.matches))
         raw (mapv #(.group matcher %) (range 1 (inc (.groupCount matcher))))
         kinds (bind/default-slot-kinds (:metadata stepdef) (count raw))
         captures (:ok (bindings/normalize-captures raw kinds ctx))
         args (if (= (:arity stepdef) (inc (count captures))) (into [ctx] captures) captures)
         thrown (binding [step/*identity-outcomes* (atom [])
                          shiftlefter.stepdefs.browser/*retry-timeout-ms* 300
                          shiftlefter.stepdefs.browser/*wait-timeout-ms* 300]
                  (try (apply (:fn stepdef) args) nil (catch Exception e e)))]
     {:calls @calls :thrown thrown})))

(defn- message [{:keys [thrown]}] (some-> thrown ex-message))

;; -----------------------------------------------------------------------------
;; 1. Count frames count the set (sl-ww3a)
;; -----------------------------------------------------------------------------

(deftest count-frames-count-the-matches-not-the-instances
  (testing "1/0/1 badges: 2 is right, 3 (the instance count) is wrong"
    (is (nil? (:thrown (run ":alice should see 2 Feed.post[*].badge elements"))))
    (is (re-find #"Expected 3 elements but found 2"
                 (or (message (run ":alice should see 3 Feed.post[*].badge elements")) "PASSED"))
        "should see 3 must fail, and say the set holds 2")
    (is (nil? (:thrown (run ":alice waits for 2 Feed.post[*].badge"))))
    (is (some? (:thrown (run ":alice waits for 3 Feed.post[*].badge")))))
  (testing "one author per post: three"
    (is (nil? (:thrown (run ":alice should see 3 Feed.post[*].author elements")))))
  (testing "no posts at all: zero"
    (is (nil? (:thrown (run ":alice should see 0 Feed.post[*].badge elements" {} #{}))))))

;; -----------------------------------------------------------------------------
;; 2. should not see: no member of the set may be visible (sl-3hdd)
;; -----------------------------------------------------------------------------

(deftest should-not-see-a-star-address-fails-when-any-match-is-visible
  (testing "1/0/1 badges, both visible: FAILS, naming how many — never a pass"
    (let [r (run ":alice should not see Feed.post[*].badge")]
      (is (= :browser/assertion-failed (:type (ex-data (:thrown r)))))
      (is (= "Expected element to NOT be visible: Feed.post[*].badge (2 of 2 matches visible)"
             (message r)))))
  (testing "an element every post holds fails on visibility, not on cardinality"
    (is (= "Expected element to NOT be visible: Feed.post[*].author (3 of 3 matches visible)"
           (message (run ":alice should not see Feed.post[*].author")))))
  (testing "one of two badges visible: still fails, 1 of 2"
    (is (= "Expected element to NOT be visible: Feed.post[*].badge (1 of 2 matches visible)"
           (message (run ":alice should not see Feed.post[*].badge" page-1-0-1 #{{:el :b3}}))))))

(deftest should-not-see-a-star-address-passes-when-none-is-visible
  (testing "badges present but hidden"
    (is (nil? (:thrown (run ":alice should not see Feed.post[*].badge" page-1-0-1 #{})))))
  (testing "no badge in any post: the empty set"
    (is (nil? (:thrown (run ":alice should not see Feed.post[*].badge"
                            (-> page-1-0-1
                                (update {:el :p1} dissoc ".badge")
                                (update {:el :p3} dissoc ".badge"))
                            #{})))))
  (testing "no posts at all"
    (is (nil? (:thrown (run ":alice should not see Feed.post[*].badge" {} #{}))))))

(deftest should-not-see-a-single-address-is-unchanged
  (is (= "Expected element to NOT be visible: Feed.post[1].badge"
         (message (run ":alice should not see Feed.post[1].badge"))))
  (is (nil? (:thrown (run ":alice should not see Feed.post[2].badge")))))

;; -----------------------------------------------------------------------------
;; 3. Every other element step: a [*] address is a cardinality error, at once
;; -----------------------------------------------------------------------------

(deftest single-element-steps-refuse-a-star-address-at-once
  (doseq [text [":alice should see Feed.post[*].badge"
                ":alice clicks Feed.post[*].badge"
                ":alice waits for Feed.post[*].badge"]]
    (testing text
      (let [t0 (System/nanoTime)
            r (run text)
            ms (/ (- (System/nanoTime) t0) 1e6)]
        (is (= :browser/target-cardinality
               (or (:type (ex-data (:thrown r)))
                   (some-> (:thrown r) ex-cause ex-data :type)))
            (str "got: " (message r)))
        (is (< ms 250) "never polled to the 300 ms deadline")
        (is (not-any? #(= :click! (:op %)) (:calls r)) "no element was acted on")))))
