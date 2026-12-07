(ns shiftlefter.browser.intent-root-test
  "sl-xcrv (Chair 11-25, superseding sl-ynav): an intent's :root, and a
   :cardinality :one collection, must find ONE. Several is a loud reference
   error naming the count and the ways out, never a silent first.

   The pinned page is sl-ynav's: a mini-cart in the header and the page cart,
   both `.cart`, each with a `.total`. The old resolver read the mini-cart's
   total for `Cart.total` and counted inside the mini-cart only. Each way out
   the error names reaches the page cart: a tightened selector, an XPath root
   (the last resort), a parent collection indexed (`Page.cart[2].total`), a
   parent collection anchored by its own :selector.

   A stub browser keyed on the locator itself models the page."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.browser.intent :as bi]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.intent.loader]))

(def ^:private page
  "[scope locator-value] → matches. The header's mini-cart is :mini, the page
   cart :main; each holds one total."
  {[:document ".cart"]                          [{:el :mini} {:el :main}]
   [:document ".page .cart"]                    [{:el :main}]
   [:document "header .cart"]                   [{:el :mini}]
   [:document "(//div[contains(@class,'cart')])[2]"] [{:el :main}]
   [:document ".page"]                          [{:el :page}]
   [{:el :page} ".cart"]                        [{:el :main}]
   [:document "body"]                           [{:el :body}]
   [{:el :body} ".cart"]                        [{:el :mini} {:el :main}]
   [{:el :mini} ".total"]                       [{:el :mini-total}]
   [{:el :main} ".total"]                       [{:el :main-total}]
   [{:el :mini} ".item"]                        [{:el :m1}]
   [{:el :main} ".item"]                        [{:el :p1} {:el :p2} {:el :p3}]})

(defn- browser [calls]
  #_{:clj-kondo/ignore [:missing-protocol-method]}
  (reify bp/IBrowser
    (query-all [_ scope locator]
      (swap! calls conj [scope locator])
      (get page [scope (-> locator :q vals first)] []))
    (query-all-pruned [_ scope locator _boundaries]
      (swap! calls conj [scope locator])
      (get page [scope (-> locator :q vals first)] []))))

(defn- cart-intents
  "Cart with `root`, plus the parent intents the ways out use."
  [root]
  {:lookup {["Cart" "total"] {:bindings {:web {:css ".total"}}}
            ["Cart" "item"] {:bindings {:web {:css ".item"}}}}
   :def-sites {"Cart" {:file "sl/glossary/intents/cart.edn" :line 1}}
   :regions {"Cart" {:root root :collections {} :elements #{"total" "item"}}
             ;; a parent whose collection falls back to Cart's own :root
             "Shop" {:root {:web {:css "body"}}
                     :collections {:cart {:intent "Cart" :cardinality :many}}
                     :elements #{}}
             ;; a parent that anchors the cart with its own :selector
             "Checkout" {:root {:web {:css ".page"}}
                         :collections {:cart {:intent "Cart" :selector {:web {:css ".cart"}}
                                              :cardinality :one}}
                         :elements #{}}}})

(defn- resolve* [intents ref & [opts]]
  (bi/resolve-target (browser (atom [])) intents ref :web (or opts {})))

(deftest a-root-that-matches-two-is-a-loud-error-never-the-first
  (let [r (resolve* (cart-intents {:web {:css ".cart"}}) "Cart.total")
        e (-> r :errors first)]
    (is (= :intent/ambiguous-root (:type e)) (pr-str r))
    (is (= {:ref "Cart.total" :intent "Cart" :count 2} (dissoc (:data e) :def-site)))
    (is (= {:file "sl/glossary/intents/cart.edn" :line 1} (get-in e [:data :def-site])))
    (testing "the message names the count and every way out"
      (is (str/includes? (:message e) "matched 2 elements"))
      (is (str/includes? (:message e) "If these are different things, give each its own intent with a root that matches only it"))
      (is (str/includes? (:message e) "a tighter selector, or one anchored inside a parent (header .cart vs main .cart)"))
      (is (str/includes? (:message e) "XPath"))
      (is (str/includes? (:message e) "If they are instances of the same thing, make 'Cart' a collection of a parent intent and index it (Page.cart[2]…)"))
      (is (< (str/index-of (:message e) "different things") (str/index-of (:message e) "same thing"))
          "separate intents first, the indexed collection second (the Chair's order)")
      (is (str/includes? (:message e) "cart.edn:1"))))
  (testing "the count frames refuse too: they never count inside the first root"
    (is (= :intent/ambiguous-root
           (-> (resolve* (cart-intents {:web {:css ".cart"}}) "Cart.item" {:terminal-all? true})
               :errors first :type)))))

(deftest every-way-out-reaches-the-page-cart
  (testing "different things, so different intents: each root anchored to find only its own"
    (is (= {:el :main-total} (resolve* (cart-intents {:web {:css ".page .cart"}}) "Cart.total")))
    (is (= {:el :mini-total} (resolve* (cart-intents {:web {:css "header .cart"}}) "Cart.total"))))
  (testing "an XPath root, the last resort"
    (is (= {:el :main-total}
           (resolve* (cart-intents {:web {:xpath "(//div[contains(@class,'cart')])[2]"}}) "Cart.total"))))
  (testing "Cart as a collection of a parent, indexed: today's Page.cart[2].total"
    (let [intents (cart-intents {:web {:css ".cart"}})]
      (is (= {:el :main-total} (resolve* intents "Shop.cart[2].total")))
      (is (= {:el :mini-total} (resolve* intents "Shop.cart[1].total")))
      (is (= 3 (count (resolve* intents "Shop.cart[2].item" {:terminal-all? true}))))))
  (testing "anchored inside a parent by that collection's :selector"
    (is (= {:el :main-total} (resolve* (cart-intents {:web {:css ".cart"}}) "Checkout.cart.total")))))

(deftest one-root-resolves-and-none-is-still-an-absence
  (is (= {:el :main-total} (resolve* (cart-intents {:web {:css ".page .cart"}}) "Cart.total")))
  (is (= :intent/root-not-found
         (-> (resolve* (cart-intents {:web {:css ".nowhere"}}) "Cart.total") :errors first :type))))

(deftest a-cardinality-one-collection-that-finds-two-is-a-loud-error
  (let [intents (assoc-in (cart-intents {:web {:css ".cart"}})
                          [:regions "Shop" :collections :cart :cardinality] :one)
        r (resolve* intents "Shop.cart.total")
        e (-> r :errors first)]
    (is (= :intent/ambiguous-collection (:type e)) (pr-str r))
    (is (= {:ref "Shop.cart.total" :collection "cart" :count 2 :cardinality :one} (:data e)))
    (is (str/includes? (:message e) "declared :cardinality :one but matched 2 instances"))
    (testing "an index still picks one"
      (is (= {:el :main-total} (resolve* intents "Shop.cart[2].total"))))
    (testing "one instance resolves"
      (is (= {:el :main-total} (resolve* (cart-intents {:web {:css ".cart"}}) "Checkout.cart.total"))))))

(deftest the-live-carts-glossary-loads-and-reads-the-same-way
  ;; The e2e test's glossary (test/fixtures/carts/intents), loaded for real,
  ;; over the stub page: the fixture is valid and means what the e2e says.
  (let [loaded (shiftlefter.intent.loader/load-all-intents "test/fixtures/carts/intents")
        intents (:ok loaded)
        b (browser (atom []))]
    (is (some? intents) (pr-str (:errors loaded)))
    (is (= :intent/ambiguous-root (-> (bi/resolve-target b intents "Cart.total" :web) :errors first :type)))
    (is (= :intent/ambiguous-collection (-> (bi/resolve-target b intents "Header.cart.total" :web) :errors first :type)))
    (is (= {:el :main-total} (bi/resolve-target b intents "Shop.cart[2].total" :web)))
    (is (= {:el :main-total} (bi/resolve-target b intents "PageCart.total" :web)))
    (is (= {:el :mini-total} (bi/resolve-target b intents "MiniCart.total" :web)))))
