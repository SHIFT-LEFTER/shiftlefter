(ns shiftlefter.browser.intent-test
  "Browser-aware intent target resolution — the flat `:nth-child` bugfix.

   These run WITHOUT a live browser: a stub IBrowser returns a known sequence of
   matches, and we assert resolution indexes by the Nth *match* (acceptance #3).
   The old mechanism rewrote the selector to `:nth-child(n)` — wrong on a
   heterogeneous sibling set. The fix is structural: resolution now hands
   query-all the *base* selector and takes the Nth of what it returns."
  (:require [clojure.test :refer [deftest is testing]]
            [shiftlefter.browser.intent :as bi]
            [shiftlefter.browser.protocol :as bp]))

;; -----------------------------------------------------------------------------
;; Fixtures
;; -----------------------------------------------------------------------------

;; Loader lookup shape: {:lookup {[intent element] {:bindings {iface binding}}}}
(def ^:private intents
  {:lookup {["Region" "tweet"] {:bindings {:web {:css ".tweet"}}}}})

(defn- stub-browser
  "Minimal IBrowser stub: `query-all`/`query-all-pruned` return `matches` and
   record each call's args into `calls`. resolve-target calls no other method.
   With hand-built fixtures (no `:boundaries`) the resolver passes a blank
   boundary, so pruning is a no-op here — the Nth-match logic is what's tested."
  [matches calls]
  #_{:clj-kondo/ignore [:missing-protocol-method]}
  (reify bp/IBrowser
    (query-all [_ scope locator]
      (swap! calls conj {:scope scope :locator locator})
      matches)
    (query-all-pruned [_ scope locator boundary-css]
      (swap! calls conj {:scope scope :locator locator :boundary boundary-css})
      matches)))

;; A heterogeneous feed: query-all (in the real adapter) returns ONLY the
;; elements matching `.tweet` — i.e. these three, with ads/separators already
;; excluded by the selector. The Nth of THIS sequence is the Nth tweet.
(def ^:private matches [{:el :tweet-0} {:el :tweet-1} {:el :tweet-2}])

;; -----------------------------------------------------------------------------
;; Non-indexed: stays pure, never touches the browser
;; -----------------------------------------------------------------------------

(deftest non-indexed-is-pure-query-target
  (testing "a bare reference resolves to {:q <base-binding>} without query-all"
    (let [calls (atom [])
          b (stub-browser matches calls)
          result (bi/resolve-target b intents "Region.tweet" :web)]
      (is (= {:q {:css ".tweet"}} result))
      (is (empty? @calls) "query-all must not be called for a non-indexed ref"))))

;; -----------------------------------------------------------------------------
;; Indexed: the Nth MATCH (the bugfix)
;; -----------------------------------------------------------------------------

(deftest positive-index-takes-nth-match
  (testing "[2] selects the 2nd MATCH, not the parent's 2nd child"
    (let [calls (atom [])
          b (stub-browser matches calls)
          result (bi/resolve-target b intents "Region.tweet[2]" :web)]
      (is (= {:el :tweet-1} result) "1-based: [2] -> index 1")
      (testing "query-all received the BASE selector — no :nth-child rewrite"
        (is (= 1 (count @calls)))
        (is (= :document (:scope (first @calls))))
        (is (= {:q {:css ".tweet"}} (:locator (first @calls)))
            "the latent :nth-child bug is gone: we index matches, not selectors")))))

(deftest first-index
  (let [b (stub-browser matches (atom []))]
    (is (= {:el :tweet-0} (bi/resolve-target b intents "Region.tweet[1]" :web)))))

(deftest negative-index-counts-from-end
  (let [b (stub-browser matches (atom []))]
    (is (= {:el :tweet-2} (bi/resolve-target b intents "Region.tweet[-1]" :web)))
    (is (= {:el :tweet-1} (bi/resolve-target b intents "Region.tweet[-2]" :web)))))

(deftest wildcard-returns-whole-collection
  (testing "[*] resolves to the full vector of element targets"
    (let [b (stub-browser matches (atom []))]
      (is (= matches (bi/resolve-target b intents "Region.tweet[*]" :web))))))

;; -----------------------------------------------------------------------------
;; Hard errors — never a silent nil (design §5)
;; -----------------------------------------------------------------------------

(deftest zero-index-is-a-hard-error
  (let [b (stub-browser matches (atom []))
        result (bi/resolve-target b intents "Region.tweet[0]" :web)]
    (is (some? (:errors result)))
    (is (= :intent/zero-index (-> result :errors first :type)))))

(deftest out-of-range-is-a-hard-error
  (testing "[5] with only 3 matches fails loud"
    (let [b (stub-browser matches (atom []))
          result (bi/resolve-target b intents "Region.tweet[5]" :web)]
      (is (some? (:errors result)))
      (is (= :intent/index-out-of-range (-> result :errors first :type)))
      (is (= 3 (-> result :errors first :data :count))))))

(deftest negative-out-of-range-is-a-hard-error
  (let [b (stub-browser matches (atom []))
        result (bi/resolve-target b intents "Region.tweet[-9]" :web)]
    (is (= :intent/index-out-of-range (-> result :errors first :type)))))

;; -----------------------------------------------------------------------------
;; Resolution failures surface as {:errors}
;; -----------------------------------------------------------------------------

(deftest unknown-element-errors
  (let [b (stub-browser matches (atom []))
        result (bi/resolve-target b intents "Region.nope[1]" :web)]
    (is (some? (:errors result)))))

(deftest parse-failure-errors
  (let [b (stub-browser matches (atom []))
        result (bi/resolve-target b intents "not a ref" :web)]
    (is (some? (:errors result)))))

;; -----------------------------------------------------------------------------
;; Nested resolution — the recursive scoped walk (sl-tl9, design §8)
;; -----------------------------------------------------------------------------
;;
;; A programmable stub: `query-all` answers from a routing fn of [scope locator],
;; so a test can model a real DOM tree (root -> instances -> nested instances ->
;; element) without a live browser. Each match is an opaque {:el <kw>} handle, as
;; the real adapter returns.

(defn- routed-browser
  "IBrowser stub whose query-all/query-all-pruned call `route` with the matched
   CSS selector and the scope; `route` returns the vector of {:el} matches.
   `route` models the DOM the live browser would return AFTER pruning, so the
   boundary arg is not applied here (the real filter is in-browser; the boundary
   threading itself is asserted in the §8.1 tests below)."
  [route]
  #_{:clj-kondo/ignore [:missing-protocol-method]}
  (reify bp/IBrowser
    (query-all [_ scope locator]
      (route scope (:css (:q locator))))
    (query-all-pruned [_ scope locator _boundary-css]
      (route scope (:css (:q locator))))))

;; Bookmarks (rooted) -> tweet[] (self-rooted Tweet) -> quoted (nested Tweet)
;;                    -> author element. ProductCard is parent-anchored (no root).
(def ^:private nested-intents
  {:lookup {["Tweet" "author"] {:bindings {:web {:css "AUTHOR"}}}
            ["ProductCard" "price"] {:bindings {:web {:css "PRICE"}}}}
   :regions
   {"Bookmarks" {:root {:web {:css "BM"}}
                 :collections {:tweet {:intent "Tweet" :cardinality :many}}
                 :elements #{}}
    "Tweet" {:root {:web {:css "TWEET"}}
             :collections {:quoted {:intent "Tweet" :optional true :count {:max 1}}}
             :elements #{"author"}}
    "FBT" {:collections {:item {:intent "ProductCard"
                                :selector {:web {:css "FBTSEL"}}
                                :cardinality :many}}
           :elements #{}}
    "ProductCard" {:collections {} :elements #{"price"}}}})

(deftest self-rooted-recursion-to-element
  (testing "Bookmarks.tweet[2].quoted.author walks root -> Nth tweet -> quoted -> author"
    (let [route (fn [scope css]
                  (cond
                    (and (= scope :document) (= css "BM")) [{:el :bm}]
                    (and (= scope {:el :bm}) (= css "TWEET")) [{:el :t0} {:el :t1} {:el :t2}]
                    (and (= scope {:el :t1}) (= css "TWEET")) [{:el :quoted}]
                    (and (= scope {:el :quoted}) (= css "AUTHOR")) [{:el :author}]
                    :else []))
          result (bi/resolve-target (routed-browser route) nested-intents
                                    "Bookmarks.tweet[2].quoted.author" :web)]
      (is (= {:el :author} result)))))

(deftest terminal-collection-nth-instance
  (testing "Bookmarks.tweet[2] returns the 2nd tweet instance handle"
    (let [route (fn [scope css]
                  (cond
                    (and (= scope :document) (= css "BM")) [{:el :bm}]
                    (and (= scope {:el :bm}) (= css "TWEET")) [{:el :t0} {:el :t1} {:el :t2}]
                    :else []))]
      (is (= {:el :t1}
             (bi/resolve-target (routed-browser route) nested-intents
                                "Bookmarks.tweet[2]" :web))))))

(deftest parent-anchored-selector-overrides-root
  (testing "FBT.item[1].price uses the parent's :selector (ProductCard has no :root)"
    (let [route (fn [scope css]
                  (cond
                    ;; FBT has no root -> document scope; :selector locates items.
                    (and (= scope :document) (= css "FBTSEL")) [{:el :c0} {:el :c1}]
                    (and (= scope {:el :c0}) (= css "PRICE")) [{:el :p0}]
                    :else []))]
      (is (= {:el :p0}
             (bi/resolve-target (routed-browser route) nested-intents
                                "FBT.item[1].price" :web))))))

(deftest wildcard-fans-out-over-collection
  (testing "Bookmarks.tweet[*].author yields one author per tweet (fan-out)"
    (let [route (fn [scope css]
                  (cond
                    (and (= scope :document) (= css "BM")) [{:el :bm}]
                    (and (= scope {:el :bm}) (= css "TWEET")) [{:el :t0} {:el :t1}]
                    (and (= scope {:el :t0}) (= css "AUTHOR")) [{:el :a0}]
                    (and (= scope {:el :t1}) (= css "AUTHOR")) [{:el :a1}]
                    :else []))]
      (is (= [{:el :a0} {:el :a1}]
             (bi/resolve-target (routed-browser route) nested-intents
                                "Bookmarks.tweet[*].author" :web)))))

  (testing "Bookmarks.tweet[*] (terminal) returns the whole instance sequence"
    (let [route (fn [scope css]
                  (cond
                    (and (= scope :document) (= css "BM")) [{:el :bm}]
                    (and (= scope {:el :bm}) (= css "TWEET")) [{:el :t0} {:el :t1}]
                    :else []))]
      (is (= [{:el :t0} {:el :t1}]
             (bi/resolve-target (routed-browser route) nested-intents
                                "Bookmarks.tweet[*]" :web))))))

(deftest heterogeneous-feed-excludes-non-tweets-by-type
  (testing "A precise component selector matches ONLY tweets — ads/separators are
            never returned, so [n] indexes real tweets with no positional drift (§7.7)"
    ;; The real feed interleaves cellInnerDiv wrappers (ad, tweet, who-to-follow,
    ;; tweet, separator, tweet). query-all by the precise `article[...]` selector
    ;; (modeled as "TWEET") returns ONLY the three tweets — the resolver never sees
    ;; the non-tweet cells. The 2nd MATCH is the 2nd real tweet, not the 2nd cell.
    (let [route (fn [scope css]
                  (cond
                    (and (= scope :document) (= css "BM")) [{:el :bm}]
                    ;; ONLY tweets come back — the heterogeneous cells are excluded.
                    (and (= scope {:el :bm}) (= css "TWEET"))
                    [{:el :tweet-a} {:el :tweet-b} {:el :tweet-c}]
                    (and (= scope {:el :tweet-b}) (= css "AUTHOR")) [{:el :author-b}]
                    :else []))
          result (bi/resolve-target (routed-browser route) nested-intents
                                    "Bookmarks.tweet[2].author" :web)]
      (is (= {:el :author-b} result)
          "2nd tweet (not 2nd cell) -> its author; no zip misalignment"))))

(deftest ambiguous-collection-without-index-is-loud
  (testing "A :many collection with >1 instance and no index errors, never guesses"
    (let [route (fn [scope css]
                  (cond
                    (and (= scope :document) (= css "BM")) [{:el :bm}]
                    (and (= scope {:el :bm}) (= css "TWEET")) [{:el :t0} {:el :t1}]
                    :else []))
          result (bi/resolve-target (routed-browser route) nested-intents
                                    "Bookmarks.tweet.author" :web)]
      (is (= :intent/ambiguous-collection (-> result :errors first :type))))))

(deftest empty-collection-without-index-is-loud
  (testing "A no-index collection that matches nothing errors loudly"
    (let [route (fn [scope css]
                  (cond
                    (and (= scope :document) (= css "BM")) [{:el :bm}]
                    :else []))
          result (bi/resolve-target (routed-browser route) nested-intents
                                    "Bookmarks.tweet.author" :web)]
      (is (= :intent/empty-collection (-> result :errors first :type))))))

(deftest root-not-found-is-loud
  (testing "A rooted intent whose root matches nothing fails loud"
    (let [route (fn [_ _] [])
          result (bi/resolve-target (routed-browser route) nested-intents
                                    "Bookmarks.tweet[1].author" :web)]
      (is (= :intent/root-not-found (-> result :errors first :type))))))

(deftest unknown-segment-is-loud
  (testing "A segment that is neither a known collection nor element errors"
    (let [route (fn [scope css]
                  (if (and (= scope :document) (= css "BM")) [{:el :bm}] []))
          result (bi/resolve-target (routed-browser route) nested-intents
                                    "Bookmarks.nonsense" :web)]
      (is (= :intent/unknown-segment (-> result :errors first :type))))))

;; -----------------------------------------------------------------------------
;; §8.1 Nearest-enclosing-instance pruning — resolver threads the boundary (sl-h7h)
;; -----------------------------------------------------------------------------
;;
;; The closest()-filter itself runs in the live browser (verified by the
;; example-05 e2e). Here we verify the RESOLVER's contribution: it derives the
;; boundary union of the component being resolved WITHIN, and passes it to
;; query-all-pruned at both match sites — at the same one-call-per-hop cost.

;; nested-intents + the :boundaries the loader precomputes for it. Bookmarks'
;; only collection is `tweet` → Tweet's root "TWEET"; Tweet's only collection is
;; `quoted` → Tweet's root "TWEET"; FBT's `item` carries :selector "FBTSEL".
(def ^:private boundaried-intents
  (assoc nested-intents
         :boundaries {"Bookmarks"   {:web [{:q {:css "TWEET"}}]}
                      "Tweet"       {:web [{:q {:css "TWEET"}}]}
                      "FBT"         {:web [{:q {:css "FBTSEL"}}]}
                      "ProductCard" {:web []}}))

(defn- recording-browser
  "IBrowser stub that records every call as {:op :scope :css :boundary} into
   `calls` and answers from `route`. Lets a test assert which boundary the
   resolver passed at each hop and how many browser calls a walk costs."
  [route calls]
  #_{:clj-kondo/ignore [:missing-protocol-method]}
  (reify bp/IBrowser
    (query-all [_ scope locator]
      (swap! calls conj {:op :query-all :scope scope :css (:css (:q locator))})
      (route scope (:css (:q locator))))
    (query-all-pruned [_ scope locator boundary-css]
      (swap! calls conj {:op :query-all-pruned :scope scope
                         :css (:css (:q locator)) :boundary boundary-css})
      (route scope (:css (:q locator))))))

(def ^:private deep-route
  "Bookmarks(BM) -> tweet[t0,t1,t2] -> t1.quoted -> quoted.author."
  (fn [scope css]
    (cond
      (and (= scope :document) (= css "BM")) [{:el :bm}]
      (and (= scope {:el :bm}) (= css "TWEET")) [{:el :t0} {:el :t1} {:el :t2}]
      (and (= scope {:el :t1}) (= css "TWEET")) [{:el :quoted}]
      (and (= scope {:el :quoted}) (= css "AUTHOR")) [{:el :author}]
      :else [])))

(deftest pruning-threads-boundary-at-every-match-site
  (testing "each collection/element hop receives the boundary union of the
            component it resolves within"
    (let [calls (atom [])
          result (bi/resolve-target (recording-browser deep-route calls)
                                    boundaried-intents
                                    "Bookmarks.tweet[2].quoted.author" :web)
          pruned (filterv #(= :query-all-pruned (:op %)) @calls)]
      (is (= {:el :author} result))
      ;; tweet (within Bookmarks), quoted (within Tweet), author (within Tweet):
      (is (= (repeat 3 [{:q {:css "TWEET"}}]) (mapv :boundary pruned))
          "boundary is the resolved-within component's collection set")
      (is (= [:quoted] (->> @calls (filter #(= "AUTHOR" (:css %))) (map :scope)
                            (map :el)))
          "author is sought inside the quoted instance (tweet[2].quoted)"))))

(deftest pruning-costs-one-browser-call-per-hop
  (testing "a 3-hop nested walk makes exactly one query per hop (+root) — the
            fused op adds no round trips (acceptance #5)"
    (let [calls (atom [])]
      (bi/resolve-target (recording-browser deep-route calls) boundaried-intents
                         "Bookmarks.tweet[2].quoted.author" :web)
      ;; root-scope (BM) + tweet + quoted + author = 4 calls, no extras.
      (is (= 4 (count @calls)))
      (is (= [:query-all :query-all-pruned :query-all-pruned :query-all-pruned]
             (mapv :op @calls))
          "root locates via query-all; the three nested hops prune"))))

(deftest flat-component-passes-blank-boundary
  (testing "a component with no collections prunes nothing (boundary blank) —
            ProductCard.price within FBT.item"
    (let [calls (atom [])
          route (fn [scope css]
                  (cond
                    (and (= scope :document) (= css "FBTSEL")) [{:el :c0} {:el :c1}]
                    (and (= scope {:el :c0}) (= css "PRICE")) [{:el :p0}]
                    :else []))
          result (bi/resolve-target (recording-browser route calls)
                                    boundaried-intents "FBT.item[1].price" :web)
          price-call (first (filter #(= "PRICE" (:css %)) @calls))]
      (is (= {:el :p0} result))
      ;; FBT.item uses FBT's boundary ("FBTSEL"); price is an element of
      ;; ProductCard, which declares no collections → blank boundary.
      (is (= [{:q {:css "FBTSEL"}}] (:boundary (first (filter #(= "FBTSEL" (:css %)) @calls)))))
      (is (= [] (:boundary price-call))
          "ProductCard has no collections → nothing to prune"))))

(deftest xpath-element-binding-resolves-under-an-active-boundary
  (testing "sl-8c3l: when the component declares collections, an XPath element
            binding goes through the pruned query like any other — the adapter
            receives the XPath locator and the boundary set; no locator rule"
    (let [xpath-intents
          {:lookup {["Tweet" "author"] {:bindings {:web {:xpath ".//author"}}}}
           :regions {"Tweet" {:root {:web {:css "TWEET"}}
                              :collections {:quoted {:intent "Tweet"}}
                              :elements #{"author"}}}
           :boundaries {"Tweet" {:web [{:q {:css "TWEET"}}]}}}
          calls (atom [])
          browser #_{:clj-kondo/ignore [:missing-protocol-method]}
          (reify bp/IBrowser
                    (query-all [_ scope locator]
                      (swap! calls conj {:op :query-all :scope scope :locator locator})
                      (if (= {:css "TWEET"} (:q locator)) [{:el :t0}] []))
                    (query-all-pruned [_ scope locator boundaries]
                      (swap! calls conj {:op :query-all-pruned :scope scope
                                         :locator locator :boundary boundaries})
                      (if (= {:xpath ".//author"} (:q locator)) [{:el :author}] [])))
          result (bi/resolve-target browser xpath-intents "Tweet.author" :web)]
      (is (= {:el :author} result))
      (is (= [{:op :query-all-pruned :scope {:el :t0}
               :locator {:q {:xpath ".//author"}} :boundary [{:q {:css "TWEET"}}]}]
             (filterv #(= :query-all-pruned (:op %)) @calls))
          "the XPath candidate and the boundary set reach the adapter in one pruned call"))))

(deftest xpath-boundary-is-threaded-like-any-other
  (testing "sl-8c3l: a collection declared with an XPath selector is a boundary
            member like a CSS one — mixed kinds in one set"
    (let [mixed-intents
          {:lookup {["Thread" "author"] {:bindings {:web {:css ".author"}}}}
           :regions {"Thread" {:collections {:posts {:intent "Post" :selector {:web {:xpath ".//article"}}}
                                             :ads {:intent "Ad" :selector {:web {:css ".ad"}}}}
                               :elements #{"author"}}}
           :boundaries {"Thread" {:web [{:q {:xpath ".//article"}} {:q {:css ".ad"}}]}}}
          calls (atom [])
          browser #_{:clj-kondo/ignore [:missing-protocol-method]}
          (reify bp/IBrowser
                    (query-all-pruned [_ _scope _locator boundaries]
                      (swap! calls conj boundaries)
                      [{:el :a}]))
          result (bi/resolve-target browser mixed-intents "Thread.author" :web)]
      (is (= {:el :a} result))
      (is (= [[{:q {:xpath ".//article"}} {:q {:css ".ad"}}]] @calls)))))

(deftest a-selector-the-browser-cannot-parse-is-a-locator-diagnostic-with-def-site
  (testing "sl-8c3l pin 3: the adapter's :browser/locator-invalid (the same
            shape on both backends) comes back as :intent/locator-invalid
            naming the ref, the part and its def-site"
    (let [intents
          {:lookup {["Thread" "author"] {:bindings {:web {:xpath "//span[@class="}}}}
           :regions {"Thread" {:collections {:posts {:intent "Post" :selector {:web {:css ".post"}}}}
                               :elements #{"author"}}}
           :boundaries {"Thread" {:web [{:q {:css ".post"}}]}}
           :def-sites {"Thread" {:file "sl/glossary/intents/thread.edn" :line 1
                                 :elements {"author" 7}}}}
          browser #_{:clj-kondo/ignore [:missing-protocol-method]}
          (reify bp/IBrowser
                    (query-all-pruned [_ _scope _locator _boundaries]
                      (throw (ex-info "invalid xpath" {:type :browser/locator-invalid
                                                       :kind :xpath :value "//span[@class="
                                                       :message "SyntaxError: The string '//span[@class=' is not a valid XPath expression."
                                                       :location "stub"}))))
          result (bi/resolve-target browser intents "Thread.author" :web)
          err (-> result :errors first)]
      (is (= :intent/locator-invalid (:type err)))
      (is (= {:file "sl/glossary/intents/thread.edn" :line 7} (-> err :data :def-site)))
      (is (= "author" (-> err :data :element)))
      (is (re-find #"thread\.edn:7" (:message err)))
      (is (re-find #"not a valid XPath" (:message err))))))

(deftest a-kind-the-pruning-script-cannot-take-is-a-diagnostic-with-def-site
  (testing "sl-nldc: the adapter's :browser/locator-unsupported (an intents map
            the loader never checked) comes back naming the ref, the element
            and its def-site, not as a bare adapter error"
    (let [intents
          {:lookup {["Thread" "more"] {:bindings {:web "text=Load more"}}}
           :regions {"Thread" {:collections {:posts {:intent "Post" :selector {:web {:css ".post"}}}}
                               :elements #{"more"}}}
           :boundaries {"Thread" {:web [{:q {:css ".post"}}]}}
           :def-sites {"Thread" {:file "sl/glossary/intents/thread.edn" :line 1
                                 :elements {"more" 9}}}}
          browser #_{:clj-kondo/ignore [:missing-protocol-method]}
          (reify bp/IBrowser
            (query-all-pruned [_ _scope locator _boundaries]
              (throw (ex-info "pruning cannot use this locator"
                              {:type :browser/locator-unsupported :locator locator}))))
          result (bi/resolve-target browser intents "Thread.more" :web)
          err (-> result :errors first)]
      (is (= :intent/element-locator-unsupported (:type err)) (pr-str result))
      (is (= {:file "sl/glossary/intents/thread.edn" :line 9} (-> err :data :def-site)))
      (is (re-find #"Thread\.more" (:message err)))
      (is (re-find #"thread\.edn:9" (:message err))))))

(deftest a-shape-only-element-is-a-named-error-at-the-step
  (testing "sl-b6dg: resolving an element whose :web binding is empty (a
            :shape for capture steps only) names the ref and its def-site
            instead of the locator layer's bare 'no valid selector key'"
    (let [intents {:lookup {["Url" "token"] {:bindings {:web {}} :shape {:source "t=(\\w+)"}}}
                   :regions {"Url" {:elements #{"token"}}}
                   :boundaries {}
                   :def-sites {"Url" {:file "sl/glossary/intents/url.edn" :line 1 :elements {"token" 3}}}}
          browser #_{:clj-kondo/ignore [:missing-protocol-method]} (reify bp/IBrowser)
          err (-> (bi/resolve-target browser intents "Url.token" :web) :errors first)]
      (is (= :intent/shape-only-element (:type err)))
      (is (re-find #"Url\.token has no web locator" (:message err)))
      (is (re-find #"url\.edn:3" (:message err))))))

;; -----------------------------------------------------------------------------
;; Two collection levels — the promised depth (sl-w4eq)
;; -----------------------------------------------------------------------------
;;
;; Thread (rooted) -> post[] (self-rooted Post) -> comment[] (parent-anchored
;; Comment, located by the post's :selector) -> author / body. An indexed
;; instance that is itself a collection root, then an index and an element
;; inside it: the depth sl-w4eq pins. The live half is the locator playground's
;; self-check on both backends; here the resolver's walk is asserted without a
;; browser. Deeper than two is incidental and deliberately NOT asserted.

(def ^:private thread-intents
  {:lookup {["Post" "author"]    {:bindings {:web {:css "PAUTHOR"}}}
            ["Comment" "author"] {:bindings {:web {:css "CAUTHOR"}}}
            ["Comment" "body"]   {:bindings {:web {:css "CBODY"}}}}
   :regions
   {"Thread"  {:root {:web {:css "THREAD"}}
               :collections {:post {:intent "Post" :cardinality :many}}
               :elements #{}}
    "Post"    {:root {:web {:css "POST"}}
               :collections {:comment {:intent "Comment"
                                       :selector {:web {:css "COMMENT"}}
                                       :cardinality :many}}
               :elements #{"author"}}
    "Comment" {:collections {} :elements #{"author" "body"}}}})

(def ^:private thread-route
  "THREAD -> post [p0 p1]; p0's comments [c00 c01 c02], p1's [c10]."
  (fn [scope css]
    (cond
      (and (= scope :document) (= css "THREAD")) [{:el :thread}]
      (and (= scope {:el :thread}) (= css "POST")) [{:el :p0} {:el :p1}]
      (and (= scope {:el :p0}) (= css "COMMENT")) [{:el :c00} {:el :c01} {:el :c02}]
      (and (= scope {:el :p1}) (= css "COMMENT")) [{:el :c10}]
      (and (= scope {:el :c00}) (= css "CAUTHOR")) [{:el :a00}]
      (and (= scope {:el :c01}) (= css "CAUTHOR")) [{:el :a01}]
      (and (= scope {:el :c02}) (= css "CAUTHOR")) [{:el :a02}]
      (and (= scope {:el :c10}) (= css "CAUTHOR")) [{:el :a10}]
      (and (= scope {:el :c02}) (= css "CBODY")) [{:el :b02}]
      :else [])))

(defn- thread-resolve [ref]
  (bi/resolve-target (routed-browser thread-route) thread-intents ref :web))

(deftest two-level-index-under-index
  (testing "Thread.post[1].comment[-1].author — a negative index at the INNER hop, scoped to the chosen post"
    (is (= {:el :a02} (thread-resolve "Thread.post[1].comment[-1].author"))))
  (testing "Thread.post[-1].comment[1].author — a negative index at the OUTER hop"
    (is (= {:el :a10} (thread-resolve "Thread.post[-1].comment[1].author"))))
  (testing "Thread.post[1].comment[3].body — a different post-index element under the inner index"
    (is (= {:el :b02} (thread-resolve "Thread.post[1].comment[3].body")))))

(deftest two-level-wildcard-under-index
  (testing "Thread.post[1].comment[*].author fans out over the chosen post's comments only"
    (is (= [{:el :a00} {:el :a01} {:el :a02}]
           (thread-resolve "Thread.post[1].comment[*].author"))))
  (testing "Thread.post[2].comment[*] (terminal) is the second post's instance sequence"
    (is (= [{:el :c10}] (thread-resolve "Thread.post[2].comment[*]")))))

(deftest two-level-inner-out-of-range-is-loud
  (testing "an out-of-range index at the inner hop reports the INNER count, never the outer"
    (let [e (-> (thread-resolve "Thread.post[2].comment[2].author") :errors first)]
      (is (= :intent/index-out-of-range (:type e)))
      (is (= 1 (:count (:data e))))
      (is (= 2 (:index (:data e)))))))

;; -----------------------------------------------------------------------------
;; sl-jmks (Tower's condition 3): the count frames and the all? path still
;; take EVERY match — strictness is the single-element steps' alone
;; -----------------------------------------------------------------------------

(deftest the-all-path-still-counts-every-match
  (testing "a bare flat reference read for a count stays the pure query — the
            adapter's element-count counts every match of it (strict_lookup_test)"
    (let [calls (atom [])
          result (bi/resolve-target (stub-browser matches calls) intents "Region.tweet" :web {:terminal-all? true})]
      (is (= {:q {:css ".tweet"}} result))
      (is (empty? @calls))))
  (testing "an indexed [*] reference is every match, no ambiguity error"
    (let [calls (atom [])
          result (bi/resolve-target (stub-browser matches calls) intents "Region.tweet[*]" :web)]
      (is (= matches result))
      (is (= 1 (count @calls)))))
  (testing "and the flat single-element path is still pure — the check is the adapters'"
    (let [calls (atom [])
          result (bi/resolve-target (stub-browser matches calls) intents "Region.tweet" :web)]
      (is (= {:q {:css ".tweet"}} result))
      (is (empty? @calls)))))

;; -----------------------------------------------------------------------------
;; sl-3hdd / sl-ww3a: a `[*]` address is a SET — every match of the rest of the
;; address in every instance, flattened in page order
;; -----------------------------------------------------------------------------
;;
;; Thread.post[*] over UNEVEN instances. Badges: p0 1, p1 0, p2 2. Comments:
;; p0 [c00], p1 none, p2 [c20 c21], one author each. Every post has one author.

(def ^:private uneven-intents
  {:lookup {["Post" "badge"]     {:bindings {:web {:css "BADGE"}}}
            ["Post" "author"]    {:bindings {:web {:css "PAUTHOR"}}}
            ["Comment" "author"] {:bindings {:web {:css "CAUTHOR"}}}
            ["Comment" "body"]   {:bindings {:web {:css "CBODY"}}}}
   :regions
   {"Thread"  {:root {:web {:css "THREAD"}}
               :collections {:post {:intent "Post" :cardinality :many}}
               :elements #{}}
    "Post"    {:root {:web {:css "POST"}}
               :collections {:comment {:intent "Comment"
                                       :selector {:web {:css "COMMENT"}}
                                       :cardinality :many}}
               :elements #{"badge" "author"}}
    "Comment" {:collections {} :elements #{"author" "body"}}}})

(def ^:private uneven-route
  (fn [scope css]
    (cond
      (and (= scope :document) (= css "THREAD")) [{:el :thread}]
      (and (= scope {:el :thread}) (= css "POST")) [{:el :p0} {:el :p1} {:el :p2}]
      (and (= scope {:el :p0}) (= css "BADGE")) [{:el :b00}]
      (and (= scope {:el :p2}) (= css "BADGE")) [{:el :b20} {:el :b21}]
      (and (= scope {:el :p0}) (= css "PAUTHOR")) [{:el :pa0}]
      (and (= scope {:el :p1}) (= css "PAUTHOR")) [{:el :pa1}]
      (and (= scope {:el :p2}) (= css "PAUTHOR")) [{:el :pa2}]
      (and (= scope {:el :p0}) (= css "COMMENT")) [{:el :c00}]
      (and (= scope {:el :p2}) (= css "COMMENT")) [{:el :c20} {:el :c21}]
      (and (= scope {:el :c00}) (= css "CAUTHOR")) [{:el :ca00}]
      (and (= scope {:el :c20}) (= css "CAUTHOR")) [{:el :ca20}]
      (and (= scope {:el :c21}) (= css "CAUTHOR")) [{:el :ca21}]
      :else [])))

(defn- uneven-resolve
  ([ref] (uneven-resolve ref {}))
  ([ref opts]
   (bi/resolve-target (routed-browser uneven-route) uneven-intents ref :web opts)))

(deftest a-star-address-is-the-flat-set-of-every-match
  (testing "Thread.post[*].badge over 1/0/2 badges is the three badges, not three instances"
    (is (= [{:el :b00} {:el :b20} {:el :b21}] (uneven-resolve "Thread.post[*].badge")))
    (is (= [{:el :b00} {:el :b20} {:el :b21}]
           (uneven-resolve "Thread.post[*].badge" {:terminal-all? true}))
        "the count frames read the same set — never a vector of vectors"))
  (testing "an element every instance holds once is one per instance, as before"
    (is (= [{:el :pa0} {:el :pa1} {:el :pa2}] (uneven-resolve "Thread.post[*].author"))))
  (testing "an indexed hop after [*]: an instance without it contributes nothing"
    (is (= [{:el :c21}] (uneven-resolve "Thread.post[*].comment[2]")))
    (is (= [{:el :ca21}] (uneven-resolve "Thread.post[*].comment[2].author")))
    (is (= [{:el :ca00} {:el :ca20}] (uneven-resolve "Thread.post[*].comment[1].author"))))
  (testing "an element no instance holds is the empty set, not an absence error"
    (is (= [] (uneven-resolve "Thread.post[*].comment[3]"))))
  (testing "a terminal bare collection after [*] is every instance's members"
    (is (= [{:el :c00} {:el :c20} {:el :c21}]
           (uneven-resolve "Thread.post[*].comment" {:terminal-all? true})))))

(deftest a-reference-error-in-any-instance-is-the-whole-address
  (testing "an un-indexed hop over two comments is ambiguous — loud, never dropped,
            though another instance resolves and a third is empty"
    (let [e (-> (uneven-resolve "Thread.post[*].comment.author") :errors first)]
      (is (= :intent/ambiguous-collection (:type e))))))

(deftest a-star-over-no-instances-is-empty
  (let [route (fn [scope css]
                (cond
                  (and (= scope :document) (= css "THREAD")) [{:el :thread}]
                  :else []))]
    (is (= [] (bi/resolve-target (routed-browser route) uneven-intents
                                 "Thread.post[*].badge" :web)))))
