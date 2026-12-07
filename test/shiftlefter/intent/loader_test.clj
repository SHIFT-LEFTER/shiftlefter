(ns shiftlefter.intent.loader-test
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.intent.loader :as loader]
            [babashka.fs :as fs]))

;; -----------------------------------------------------------------------------
;; Test Fixtures — Temp Directory with Intent Files
;; -----------------------------------------------------------------------------

(defn- create-temp-intents-dir
  "Create a temp directory with intent files for testing."
  [files]
  (let [dir (fs/create-temp-dir {:prefix "intents-test-"})]
    (doseq [[filename content] files]
      (spit (fs/file dir filename) content))
    dir))

(defn- cleanup-temp-dir
  "Remove temp directory and contents."
  [dir]
  (fs/delete-tree dir))

;; -----------------------------------------------------------------------------
;; Valid Intent Loading
;; -----------------------------------------------------------------------------

(deftest load-valid-intent-file
  (let [dir (create-temp-intents-dir
             {"login.edn"
              (pr-str {:intent "Login"
                       :description "User authentication"
                       :elements
                       {:email {:description "Email field"
                                :bindings {:web {:css "#email"}}}
                        :submit {:description "Submit button"
                                 :bindings {:web {:css "button[type=submit]"}
                                            :mobile {:accessibility-id "login-btn"}}}}})})]
    (try
      (let [result (loader/load-all-intents (str dir))]
        (is (:ok result) "Should load successfully")
        (is (= ["Login"] (:intents (:ok result))))
        (is (= {:css "#email"}
               (:ok (loader/get-binding (:ok result) "Login" "email" :web))))
        (is (= {:accessibility-id "login-btn"}
               (:ok (loader/get-binding (:ok result) "Login" "submit" :mobile)))))
      (finally
        (cleanup-temp-dir dir)))))

(deftest load-multiple-intent-files
  (let [dir (create-temp-intents-dir
             {"login.edn"
              (pr-str {:intent "Login"
                       :elements
                       {:submit {:bindings {:web {:css "#login-submit"}}}}})
              "checkout.edn"
              (pr-str {:intent "Checkout"
                       :elements
                       {:pay-button {:bindings {:web {:css "#pay"}}}}})})]
    (try
      (let [result (loader/load-all-intents (str dir))]
        (is (:ok result))
        (is (= 2 (count (:intents (:ok result)))))
        (is (loader/known-intent? (:ok result) "Login"))
        (is (loader/known-intent? (:ok result) "Checkout"))
        (is (loader/known-element? (:ok result) "Login" "submit"))
        (is (loader/known-element? (:ok result) "Checkout" "pay-button")))
      (finally
        (cleanup-temp-dir dir)))))

(deftest load-empty-directory
  (let [dir (fs/create-temp-dir {:prefix "intents-empty-"})]
    (try
      (let [result (loader/load-all-intents (str dir))]
        (is (:ok result))
        (is (empty? (:intents (:ok result))))
        (is (empty? (:lookup (:ok result)))))
      (finally
        (cleanup-temp-dir dir)))))

(deftest load-nonexistent-directory
  (let [result (loader/load-all-intents "/nonexistent/path/intents")]
    (is (:ok result) "Missing directory should be OK (intents optional)")
    (is (empty? (:intents (:ok result))))))

;; -----------------------------------------------------------------------------
;; Casing Validation
;; -----------------------------------------------------------------------------

(deftest reject-lowercase-intent-name
  (let [dir (create-temp-intents-dir
             {"bad.edn"
              (pr-str {:intent "login"  ;; should be "Login"
                       :elements
                       {:submit {:bindings {:web {:css "#submit"}}}}})})]
    (try
      (let [result (loader/load-all-intents (str dir))]
        (is (:errors result))
        (is (= :intent/invalid-name
               (-> result :errors first :type))))
      (finally
        (cleanup-temp-dir dir)))))

(deftest reject-uppercase-element-name
  (let [dir (create-temp-intents-dir
             {"bad.edn"
              (pr-str {:intent "Login"
                       :elements
                       {:Submit {:bindings {:web {:css "#submit"}}}}})})]  ;; should be :submit
    (try
      (let [result (loader/load-all-intents (str dir))]
        (is (:errors result))
        (is (= :intent/invalid-element-name
               (-> result :errors first :type))))
      (finally
        (cleanup-temp-dir dir)))))

(deftest accept-valid-casing-variants
  (let [dir (create-temp-intents-dir
             {"valid.edn"
              (pr-str {:intent "FrequentlyBoughtTogether"
                       :elements
                       {:add-to-cart {:bindings {:web {:css "#add"}}}
                        :item_image {:bindings {:web {:css ".img"}}}
                        :submit2 {:bindings {:web {:css "#s2"}}}
                        ;; sl-ectw: lowerCamel reads too (a shaped element's
                        ;; name must be binding-legal).
                        :smsCode {:bindings {:web {:css "#code"}}}
                        :placeOrder {:bindings {:web {:css "#place"}}}}})})]
    (try
      (let [result (loader/load-all-intents (str dir))]
        (is (:ok result) (str "Should accept valid casing: " (:errors result))))
      (finally
        (cleanup-temp-dir dir)))))

;; -----------------------------------------------------------------------------
;; Structure Validation
;; -----------------------------------------------------------------------------

(deftest reject-missing-intent-key
  (let [dir (create-temp-intents-dir
             {"bad.edn"
              (pr-str {:elements {:submit {:bindings {:web {:css "#s"}}}}})})]
    (try
      (let [result (loader/load-all-intents (str dir))]
        (is (:errors result))
        (is (= :intent/missing-intent-key
               (-> result :errors first :type))))
      (finally
        (cleanup-temp-dir dir)))))

(deftest reject-missing-elements-key
  (let [dir (create-temp-intents-dir
             {"bad.edn"
              (pr-str {:intent "Login"})})]
    (try
      (let [result (loader/load-all-intents (str dir))]
        (is (:errors result))
        (is (= :intent/missing-elements
               (-> result :errors first :type))))
      (finally
        (cleanup-temp-dir dir)))))

(deftest reject-missing-bindings
  (let [dir (create-temp-intents-dir
             {"bad.edn"
              (pr-str {:intent "Login"
                       :elements
                       {:submit {:description "No bindings!"}}})})]
    (try
      (let [result (loader/load-all-intents (str dir))]
        (is (:errors result))
        (is (= :intent/missing-bindings
               (-> result :errors first :type))))
      (finally
        (cleanup-temp-dir dir)))))

(deftest reject-empty-bindings
  (let [dir (create-temp-intents-dir
             {"bad.edn"
              (pr-str {:intent "Login"
                       :elements
                       {:submit {:bindings {}}}})})]
    (try
      (let [result (loader/load-all-intents (str dir))]
        (is (:errors result))
        (is (= :intent/missing-bindings
               (-> result :errors first :type))))
      (finally
        (cleanup-temp-dir dir)))))

;; -----------------------------------------------------------------------------
;; Duplicate Detection
;; -----------------------------------------------------------------------------

(deftest reject-duplicate-intent-names
  (let [dir (create-temp-intents-dir
             {"login1.edn"
              (pr-str {:intent "Login"
                       :elements {:a {:bindings {:web {:css "#a"}}}}})
              "login2.edn"
              (pr-str {:intent "Login"  ;; duplicate!
                       :elements {:b {:bindings {:web {:css "#b"}}}}})})]
    (try
      (let [result (loader/load-all-intents (str dir))]
        (is (:errors result))
        (is (= :intent/duplicate-intent
               (-> result :errors first :type))))
      (finally
        (cleanup-temp-dir dir)))))

;; -----------------------------------------------------------------------------
;; Query Functions
;; -----------------------------------------------------------------------------

(deftest get-binding-errors
  (let [dir (create-temp-intents-dir
             {"login.edn"
              (pr-str {:intent "Login"
                       :elements
                       {:submit {:bindings {:web {:css "#submit"}}}}})})]
    (try
      (let [result (loader/load-all-intents (str dir))
            intents (:ok result)]
        ;; Unknown intent/element
        (let [err (loader/get-binding intents "Unknown" "submit" :web)]
          (is (:error err))
          (is (= :intent/unknown-element (-> err :error :type))))
        ;; Unknown element
        (let [err (loader/get-binding intents "Login" "unknown" :web)]
          (is (:error err))
          (is (= :intent/unknown-element (-> err :error :type))))
        ;; No binding for interface
        (let [err (loader/get-binding intents "Login" "submit" :mobile)]
          (is (:error err))
          (is (= :intent/no-binding-for-interface (-> err :error :type)))
          (is (= [:web] (-> err :error :available-interfaces)))))
      (finally
        (cleanup-temp-dir dir)))))

(deftest elements-of-intent-query
  (let [dir (create-temp-intents-dir
             {"login.edn"
              (pr-str {:intent "Login"
                       :elements
                       {:email {:bindings {:web {:css "#e"}}}
                        :password {:bindings {:web {:css "#p"}}}
                        :submit {:bindings {:web {:css "#s"}}}}})})]
    (try
      (let [result (loader/load-all-intents (str dir))
            intents (:ok result)
            elements (loader/elements-of-intent intents "Login")]
        (is (= 3 (count elements)))
        (is (every? #{"email" "password" "submit"} elements)))
      (finally
        (cleanup-temp-dir dir)))))

;; -----------------------------------------------------------------------------
;; EDN Parse Errors
;; -----------------------------------------------------------------------------

(deftest reject-invalid-edn
  (let [dir (create-temp-intents-dir
             {"bad.edn" "{:intent \"Login\" :elements {invalid edn here}}"})]
    (try
      (let [result (loader/load-all-intents (str dir))]
        (is (:errors result))
        (is (= :intent/parse-failed
               (-> result :errors first :type))))
      (finally
        (cleanup-temp-dir dir)))))

;; -----------------------------------------------------------------------------
;; Collection Flag
;; -----------------------------------------------------------------------------

(deftest collection-flag-preserved
  (let [dir (create-temp-intents-dir
             {"grades.edn"
              (pr-str {:intent "Grades"
                       :elements
                       {:assignment {:collection true
                                     :bindings {:web {:css ".assignment-row"}}}}})})]
    (try
      (let [result (loader/load-all-intents (str dir))
            intents (:ok result)
            entry (get (:lookup intents) ["Grades" "assignment"])]
        (is (:collection entry) "Collection flag should be preserved"))
      (finally
        (cleanup-temp-dir dir)))))

;; -----------------------------------------------------------------------------
;; :collections / :root nesting schema (sl-tl9)
;; -----------------------------------------------------------------------------

(deftest loads-collections-and-root-into-regions
  (testing "A self-rooted Bookmarks+Tweet pair loads; :regions is populated"
    (let [dir (create-temp-intents-dir
               {"bookmarks.edn"
                (pr-str {:intent "Bookmarks"
                         :root {:web {:css "[aria-label^='Timeline: Bookmarks']"}}
                         :collections {:tweet {:intent "Tweet" :cardinality :many}}
                         :elements {:title {:bindings {:web {:css "h2"}}}}})
                "tweet.edn"
                (pr-str {:intent "Tweet"
                         :reusable true
                         :root {:web {:css "article[data-testid='tweet']"}}
                         :elements {:author {:bindings {:web {:css "[data-testid='User-Name']"}}}}
                         :collections {:quoted {:intent "Tweet" :optional true :count {:max 1}}}})})]
      (try
        (let [result (loader/load-all-intents (str dir))
              intents (:ok result)]
          (is (:ok result) "Should load successfully")
          (is (= #{"Bookmarks" "Tweet"} (set (keys (:regions intents)))))
          (is (= {:intent "Tweet" :cardinality :many}
                 (loader/get-collection intents "Bookmarks" "tweet")))
          (is (= {:web {:css "article[data-testid='tweet']"}}
                 (loader/get-root intents "Tweet")))
          (is (true? (:reusable (loader/get-region intents "Tweet")))
              "the :reusable marker is preserved")
          ;; :lookup stays element-keyed and still works for nested elements.
          (is (= {:css "[data-testid='User-Name']"}
                 (:ok (loader/get-binding intents "Tweet" "author" :web)))))
        (finally
          (cleanup-temp-dir dir))))))

(deftest flat-intents-load-unchanged-no-root-required
  (testing "An existing flat intent (no :root, no :collections) still loads"
    (let [dir (create-temp-intents-dir
               {"login.edn"
                (pr-str {:intent "Login"
                         :elements {:submit {:bindings {:web {:css "button"}}}}})})]
      (try
        (let [result (loader/load-all-intents (str dir))
              intents (:ok result)]
          (is (:ok result) "Flat files need no migration")
          (is (nil? (loader/get-root intents "Login")))
          (is (= {} (:collections (loader/get-region intents "Login")))))
        (finally
          (cleanup-temp-dir dir))))))

(deftest collections-only-intent-loads-without-elements
  (testing "§7.2 — a collections-only intent may omit :elements entirely"
    (let [dir (create-temp-intents-dir
               {"timeline.edn"
                (pr-str {:intent "Timeline"
                         :collections {:tweet {:intent "Tweet" :cardinality :many}}})
                "tweet.edn"
                (pr-str {:intent "Tweet"
                         :root {:web {:css "article[data-testid='tweet']"}}
                         :elements {:author {:bindings {:web {:css "[data-testid='User-Name']"}}}}})})]
      (try
        (let [result (loader/load-all-intents (str dir))
              intents (:ok result)]
          (is (:ok result) "collections-only intent loads with no :elements key")
          (is (nil? (:errors result)))
          (is (= #{} (:elements (loader/get-region intents "Timeline")))
              "its element set is empty")
          (is (= {:tweet {:intent "Tweet" :cardinality :many}}
                 (:collections (loader/get-region intents "Timeline")))))
        (finally
          (cleanup-temp-dir dir))))))

(deftest no-selector-no-root-is-a-loud-load-error
  (testing "§7.5 — a collection referencing a rootless component with no :selector"
    (let [dir (create-temp-intents-dir
               {"fbt.edn"
                (pr-str {:intent "FrequentlyBoughtTogether"
                         :collections {:item {:intent "ProductCard"}}
                         :elements {:heading {:bindings {:web {:css "h3"}}}}})
                "product-card.edn"
                (pr-str {:intent "ProductCard"
                         :elements {:price {:bindings {:web {:css ".a-price"}}}}})})]
      (try
        (let [result (loader/load-all-intents (str dir))]
          (is (:errors result))
          (is (= :intent/missing-anchor (-> result :errors first :type)))
          (is (= (str "FrequentlyBoughtTogether.item references ProductCard, "
                      "which declares no :root and was given no :selector "
                      "— add one or the other.")
                 (-> result :errors first :message))))
        (finally
          (cleanup-temp-dir dir))))))

(deftest parent-selector-satisfies-anchor
  (testing "A rootless component is fine when the parent supplies a :selector"
    (let [dir (create-temp-intents-dir
               {"fbt.edn"
                (pr-str {:intent "FrequentlyBoughtTogether"
                         :collections {:item {:intent "ProductCard"
                                              :selector {:web {:css ".fbt-item"}}}}
                         :elements {:heading {:bindings {:web {:css "h3"}}}}})
                "product-card.edn"
                (pr-str {:intent "ProductCard"
                         :elements {:price {:bindings {:web {:css ".a-price"}}}}})})]
      (try
        (is (:ok (loader/load-all-intents (str dir))))
        (finally
          (cleanup-temp-dir dir))))))

(deftest unrooted-does-not-satisfy-anchor
  (testing ":unrooted is NOT a concrete root — still a load error without :selector"
    (let [dir (create-temp-intents-dir
               {"fbt.edn"
                (pr-str {:intent "FrequentlyBoughtTogether"
                         :collections {:item {:intent "ProductCard"}}
                         :elements {:heading {:bindings {:web {:css "h3"}}}}})
                "product-card.edn"
                (pr-str {:intent "ProductCard"
                         :root :unrooted
                         :elements {:price {:bindings {:web {:css ".a-price"}}}}})})]
      (try
        (is (= :intent/missing-anchor
               (-> (loader/load-all-intents (str dir)) :errors first :type)))
        (finally
          (cleanup-temp-dir dir))))))

(deftest unknown-referenced-component-is-a-load-error
  (testing "A collection referencing an unloaded intent fails loud"
    (let [dir (create-temp-intents-dir
               {"timeline.edn"
                (pr-str {:intent "Timeline"
                         :collections {:tweet {:intent "Tweet"}}
                         :elements {:heading {:bindings {:web {:css "h2"}}}}})})]
      (try
        (is (= :intent/unknown-component
               (-> (loader/load-all-intents (str dir)) :errors first :type)))
        (finally
          (cleanup-temp-dir dir))))))

(deftest collection-element-name-collision-rejected
  (testing "A name used as both element and collection is a loud error"
    (let [dir (create-temp-intents-dir
               {"x.edn"
                (pr-str {:intent "X"
                         :root {:web {:css "#x"}}
                         :collections {:item {:intent "X"}}
                         :elements {:item {:bindings {:web {:css ".item"}}}}})})]
      (try
        (is (= :intent/name-collision
               (-> (loader/load-all-intents (str dir)) :errors first :type)))
        (finally
          (cleanup-temp-dir dir))))))

(deftest invalid-collection-shape-rejected
  (testing "A collection missing its :intent reference is rejected"
    (let [dir (create-temp-intents-dir
               {"x.edn"
                (pr-str {:intent "X"
                         :collections {:item {:cardinality :many}}
                         :elements {:heading {:bindings {:web {:css "h1"}}}}})})]
      (try
        (is (= :intent/missing-collection-intent
               (-> (loader/load-all-intents (str dir)) :errors first :type)))
        (finally
          (cleanup-temp-dir dir))))))

;; -----------------------------------------------------------------------------
;; §8.1 instance-boundary precompute + load validation (sl-h7h)
;; -----------------------------------------------------------------------------

(deftest computes-web-boundary-set-from-collections
  (testing "a component's :web boundary is the SET of its collections'
            effective instance selectors (:selector else component :root),
            resolved, in declaration order (sl-8c3l)"
    (let [dir (create-temp-intents-dir
               {"post.edn"
                (pr-str {:intent "Post"
                         :root {:web {:css "article[data-testid='post']"}}
                         :elements {:author {:bindings {:web {:css "[data-testid='author']"}}}}
                         :collections {:quoted  {:intent "Post" :optional true}
                                       :comment {:intent "Comment" :cardinality :many}}})
                "comment.edn"
                (pr-str {:intent "Comment"
                         :root {:web {:css "[data-testid='comment']"}}
                         :elements {:body {:bindings {:web {:css "[data-testid='body']"}}}}})})]
      (try
        (let [intents (:ok (loader/load-all-intents (str dir)))]
          ;; quoted -> Post root; comment -> Comment root. The set, in order.
          (is (= [{:q {:css "article[data-testid='post']"}} {:q {:css "[data-testid='comment']"}}]
                 (loader/get-boundaries intents "Post" :web)))
          ;; Comment declares no collections → empty boundary (nothing to prune).
          (is (= [] (loader/get-boundaries intents "Comment" :web))))
        (finally
          (cleanup-temp-dir dir))))))

(deftest boundary-selector-prefers-collection-selector-over-root
  (testing "a parent :selector overrides the component :root in the boundary union"
    (let [dir (create-temp-intents-dir
               {"fbt.edn"
                (pr-str {:intent "FBT"
                         :collections {:item {:intent "ProductCard"
                                              :selector {:web {:css ".fbt-item"}}}}
                         :elements {:heading {:bindings {:web {:css "h3"}}}}})
                "product-card.edn"
                (pr-str {:intent "ProductCard"
                         :root {:web {:css ".never-used-as-boundary"}}
                         :elements {:price {:bindings {:web {:css ".a-price"}}}}})})]
      (try
        (let [intents (:ok (loader/load-all-intents (str dir)))]
          (is (= [{:q {:css ".fbt-item"}}] (loader/get-boundaries intents "FBT" :web))))
        (finally
          (cleanup-temp-dir dir))))))

(deftest xpath-boundary-selector-loads-into-the-set
  (testing "sl-8c3l — a boundary whose :web selector is XPath loads and joins
            the set as an :xpath locator (the old CSS-only rule was an artifact
            of closest(); the boundary is now a set of elements)"
    (let [dir (create-temp-intents-dir
               {"feed.edn"
                (pr-str {:intent "Feed"
                         :root {:web {:css "[data-testid='feed']"}}
                         :collections {:post {:intent "Post"
                                              :selector {:web {:xpath "//article"}}}}
                         :elements {}})
                "post.edn"
                (pr-str {:intent "Post"
                         :root {:web {:css "article"}}
                         :elements {:author {:bindings {:web {:css ".a"}}}}})})]
      (try
        (let [result (loader/load-all-intents (str dir))]
          (is (nil? (:errors result)) (pr-str (:errors result)))
          (is (= [{:q {:xpath "//article"}}]
                 (loader/get-boundaries (:ok result) "Feed" :web))))
        (finally
          (cleanup-temp-dir dir))))))

(deftest unknown-interface-boundary-is-blank
  (testing "get-boundaries returns [] for an unknown intent or non-:web
            interface (no pruning rather than a crash)"
    (let [dir (create-temp-intents-dir
               {"login.edn"
                (pr-str {:intent "Login"
                         :elements {:submit {:bindings {:web {:css "button"}}}}})})]
      (try
        (let [intents (:ok (loader/load-all-intents (str dir)))]
          (is (= [] (loader/get-boundaries intents "Login" :web)))
          (is (= [] (loader/get-boundaries intents "Login" :mobile)))
          (is (= [] (loader/get-boundaries intents "Nonexistent" :web))))
        (finally
          (cleanup-temp-dir dir))))))

;; -----------------------------------------------------------------------------
;; :location — named locations (sl-3jr4)
;; -----------------------------------------------------------------------------

(deftest location-loads-into-region
  (testing "An intent may declare :location; get-location returns it per-interface"
    (let [dir (create-temp-intents-dir
               {"feed.edn"
                (pr-str {:intent "Feed"
                         :location {:web {:path "/feed"}}
                         :elements {:title {:bindings {:web {:css "h1"}}}}})})]
      (try
        (let [result (loader/load-all-intents (str dir))
              intents (:ok result)]
          (is (:ok result) "Should load successfully")
          (is (= {:web {:path "/feed"}} (loader/get-location intents "Feed")))
          (is (= {:web {:path "/feed"}}
                 (:location (loader/get-region intents "Feed")))))
        (finally
          (cleanup-temp-dir dir))))))

(deftest location-is-optional-for-component-intents
  (testing "AC 8 — an intent without :location loads clean; get-location is nil"
    (let [dir (create-temp-intents-dir
               {"card.edn"
                (pr-str {:intent "ProductCard"
                         :elements {:price {:bindings {:web {:css ".price"}}}}})})]
      (try
        (let [result (loader/load-all-intents (str dir))
              intents (:ok result)]
          (is (:ok result) "No :location, no complaint")
          (is (nil? (loader/get-location intents "ProductCard")))
          (is (nil? (loader/get-location intents "Nonexistent"))))
        (finally
          (cleanup-temp-dir dir))))))

(deftest location-open-map-binding-is-valid
  (testing "Forward-compat guard (sl-4mv8): a binding map without :path is legal"
    (let [dir (create-temp-intents-dir
               {"feed.edn"
                (pr-str {:intent "Feed"
                         :location {:web {}}
                         :elements {:title {:bindings {:web {:css "h1"}}}}})})]
      (try
        (let [result (loader/load-all-intents (str dir))]
          (is (:ok result) "Open map: extra/absent keys are not a load error")
          (is (= {:web {}} (loader/get-location (:ok result) "Feed"))))
        (finally
          (cleanup-temp-dir dir))))))

(deftest parametric-location-paths-load
  (testing "sl-ltlf: :name parameter segments and a trailing * splat are admitted, kept verbatim"
    (doseq [path ["/article/:slug" "/profile/:username/favorites" "/docs/*" "/api/:v/*" "/"]]
      (let [dir (create-temp-intents-dir
                 {"x.edn" (pr-str {:intent "X" :location {:web {:path path}}
                                   :elements {:t {:bindings {:web {:css "h1"}}}}})})]
        (try
          (let [result (loader/load-all-intents (str dir))]
            (is (:ok result) (str "should load " path))
            (is (= path (get-in (loader/get-location (:ok result) "X") [:web :path]))))
          (finally
            (cleanup-temp-dir dir)))))))

(deftest router-syntax-in-location-path-is-a-load-error
  (testing "sl-ltlf: anything beyond the two forms is :intent/invalid-location naming the path and the grammar, def-site = the file"
    (doseq [path ["/a/*/b" "/a/:" "/a/:slug?" "/a/(x)" "/a/{slug}" "/a/:1st" "/a/b*"]]
      (let [dir (create-temp-intents-dir
                 {"x.edn" (pr-str {:intent "X" :location {:web {:path path}}
                                   :elements {:t {:bindings {:web {:css "h1"}}}}})})]
        (try
          (let [result (loader/load-all-intents (str dir))
                err (first (:errors result))]
            (is (:errors result) (str "should reject " path))
            (is (= :intent/invalid-location (:type err)) path)
            (is (re-find #"is not a path pattern" (str (:message err))) path)
            (is (.contains ^String (str (:message err)) (pr-str path)) "the offending path is quoted")
            (is (re-find #"x\.edn$" (str (:path err))) "def-site: the intent file"))
          (finally
            (cleanup-temp-dir dir)))))))

(deftest invalid-location-shapes-rejected
  (testing "Bare strings, non-map bindings, and bad paths are loud load errors"
    (doseq [bad-location ["\"/feed\""                 ; bare string, not a map
                          "{:web \"/feed\"}"          ; binding is a string
                          "{}"                        ; empty per-interface map
                          "{:web {:path \"feed\"}}"   ; path missing leading /
                          "{:web {:path 42}}"]]       ; path not a string
      (let [dir (create-temp-intents-dir
                 {"feed.edn"
                  (str "{:intent \"Feed\" :location " bad-location
                       " :elements {:title {:bindings {:web {:css \"h1\"}}}}}")})]
        (try
          (let [result (loader/load-all-intents (str dir))]
            (is (:errors result) (str "Should reject :location " bad-location))
            (is (= :intent/invalid-location (-> result :errors first :type))
                (str "Error type for " bad-location)))
          (finally
            (cleanup-temp-dir dir)))))))

;; -----------------------------------------------------------------------------
;; :shape (sl-ectw)
;; -----------------------------------------------------------------------------

(defn- load-shape
  "Load one intent whose element `el` declares `shape`; returns the result."
  [el shape]
  (let [dir (create-temp-intents-dir
             {"reset.edn"
              (pr-str {:intent "Reset"
                       :elements {el {:bindings {:sms {}} :shape shape}}})})]
    (try
      (loader/load-all-intents (str dir))
      (finally
        (cleanup-temp-dir dir)))))

(defn- shape-error-type [el shape]
  (-> (load-shape el shape) :errors first :type))

(deftest shape-single-unnamed-group-binds-to-the-element
  (let [result (load-shape :smsCode "code is: (\\d{6})")
        shape (:ok (loader/get-shape (:ok result) "Reset" "smsCode"))]
    (is (:ok result) (pr-str (:errors result)))
    (is (= "code is: (\\d{6})" (:source shape)) "authored source kept")
    (is (= "code is: (?<smsCode>\\d{6})" (:pattern shape)) "effective source renamed")
    (is (= #{:smsCode} (:names shape)))
    (is (= 1 (:group-count shape)))))

(deftest shape-single-named-group-must-carry-the-element-name
  (is (:ok (load-shape :smsCode "code (?<smsCode>\\d+)")))
  (is (= :intent/shape-group-name-mismatch
         (shape-error-type :smsCode "code (?<code>\\d+)"))
      "two names for one value is the defect"))

(deftest shape-single-group-needs-a-bindable-element-name
  (is (= :intent/shape-name-not-bindable
         (shape-error-type :sms-code "code (\\d+)")))
  (is (= :intent/shape-name-not-bindable
         (shape-error-type :sms_code "code (\\d+)"))))

(deftest shape-several-groups-must-all-be-named
  (is (:ok (load-shape :order "(?<orderNumber>[A-Z0-9-]+) for (?<amount>[0-9.]+)")))
  (is (= :intent/shape-unnamed-groups
         (shape-error-type :order "(?<orderNumber>[A-Z0-9-]+) for ([0-9.]+)")))
  (testing "a multi-group shape on a kebab element is fine — its names are the groups'"
    (is (:ok (load-shape :order-line "(?<orderNumber>[A-Z0-9-]+) for (?<amount>[0-9.]+)")))))

(deftest shape-load-errors
  (is (= :intent/shape-without-group (shape-error-type :total "\\$\\d+"))
      "constant text is content, not a shape")
  (is (= :intent/invalid-shape-pattern (shape-error-type :total "(")))
  (is (= :intent/invalid-shape (shape-error-type :total 42)))
  (is (= :intent/shape-has-token (shape-error-type :total "{code} (\\d+)"))
      "a shape is scenario-independent")
  (is (:ok (load-shape :total "\\{code\\} (\\d+)")) "escaped braces are literal")
  (is (:ok (load-shape :total "(\\d{6})")) "a {6} quantifier is not a token"))

(deftest shape-errors-carry-the-element-def-site
  (let [dir (create-temp-intents-dir
             {"reset.edn" (str "{:intent \"Reset\"\n"
                               " :elements\n"
                               " {:email {:bindings {:web {:id \"e\"}}}\n"
                               "  :total {:bindings {:web {:id \"t\"}}\n"
                               "          :shape \"\\\\$\\\\d+\"}}}")})]
    (try
      (let [err (-> (loader/load-all-intents (str dir)) :errors first)]
        (is (= :intent/shape-without-group (:type err)))
        (is (= :total (:element err)))
        (is (= 4 (:line err)) "the element's own line, not the file's"))
      (finally
        (cleanup-temp-dir dir)))))

(deftest shape-rename-scanner-traps
  (testing "the one-group rename lands on the capturing paren, not a
            lookbehind, a quoted paren, an escaped paren, a class member,
            a non-capturing group or an inline flag (tower C2)"
    (doseq [[src expected] [["(?<=\\$)(\\d+)"     "(?<=\\$)(?<total>\\d+)"]
                            ["(?<!x)(\\d+)"        "(?<!x)(?<total>\\d+)"]
                            ["\\Q(\\E(\\d+)"      "\\Q(\\E(?<total>\\d+)"]
                            ["\\((\\d+)"          "\\((?<total>\\d+)"]
                            ["[(](\\d+)"          "[(](?<total>\\d+)"]
                            ["[a[(]](\\d+)"       "[a[(]](?<total>\\d+)"]
                            ["(?:a|b)(\\d+)"      "(?:a|b)(?<total>\\d+)"]
                            ["(?i)(\\d+)"         "(?i)(?<total>\\d+)"]
                            ["(?<total>\\d+)"     "(?<total>\\d+)"]]]
      (let [result (load-shape :total src)]
        (is (:ok result) (str src " → " (pr-str (:errors result))))
        (is (= expected (:pattern (:ok (loader/get-shape (:ok result) "Reset" "total"))))
            src)))))

(deftest get-shape-and-element-def-site
  (let [dir (create-temp-intents-dir
             {"checkout.edn" (str "{:intent \"Checkout\"\n"
                                  " :elements {:total {:bindings {:web {:id \"t\"}}\n"
                                  "                    :shape \"\\\\$(\\\\d+)\"}\n"
                                  "            :note {:bindings {:web {:id \"n\"}}}}}")})]
    (try
      (let [intents (:ok (loader/load-all-intents (str dir)))]
        (is (= #{:total} (-> (loader/get-shape intents "Checkout" "total") :ok :names)))
        (let [err (:error (loader/get-shape intents "Checkout" "note"))]
          (is (= :intent/element-has-no-shape (:type err)))
          (is (= 4 (-> err :def-site :line))))
        (is (= :intent/unknown-element
               (-> (loader/get-shape intents "Checkout" "nope") :error :type)))
        (is (= 2 (:line (loader/element-def-site intents "Checkout" "total"))))
        (is (nil? (loader/element-def-site intents "Nope" "x"))))
      (finally
        (cleanup-temp-dir dir)))))

;; -----------------------------------------------------------------------------
;; :role / :name identity (sl-37b2)
;; -----------------------------------------------------------------------------

(defn- load-identity
  "Load one intent whose element :submit carries `extra` keys beside its
   binding; returns the loader result."
  [extra]
  (let [dir (create-temp-intents-dir
             {"checkout.edn"
              (str "{:intent \"Checkout\"\n"
                   " :elements {:submit {:bindings {:web {:testid \"checkout.submitOrder\"}}\n"
                   "                     " (subs (pr-str extra) 1 (dec (count (pr-str extra)))) "}}}")})]
    (try
      (loader/load-all-intents (str dir))
      (finally
        (cleanup-temp-dir dir)))))

(deftest identity-loads-and-is-readable
  (testing "both keys"
    (let [r (load-identity {:role "button" :name "Place order"})]
      (is (:ok r) (pr-str (:errors r)))
      (is (= {:role "button" :name "Place order"}
             (loader/get-identity (:ok r) "Checkout" "submit")))))
  (testing "either key alone"
    (is (= {:role "button"} (loader/get-identity (:ok (load-identity {:role "button"})) "Checkout" "submit")))
    (is (= {:name "Place order"} (loader/get-identity (:ok (load-identity {:name "Place order"})) "Checkout" "submit"))))
  (testing "the name is whitespace-normalized at load"
    (is (= {:name "Place order"} (loader/get-identity (:ok (load-identity {:name " Place\n order "})) "Checkout" "submit"))))
  (testing "undeclared → nil, unknown element → nil (the no-read path)"
    (let [r (load-identity {})]
      (is (nil? (loader/get-identity (:ok r) "Checkout" "submit")))
      (is (nil? (loader/get-identity (:ok r) "Checkout" "nope"))))))

(deftest identity-errors-are-planning-errors-with-the-def-site-line
  (testing "a role outside the closed set"
    (let [e (first (:errors (load-identity {:role "buton"})))]
      (is (= :intent/invalid-role (:type e)))
      (is (re-find #"Element :submit in intent \"Checkout\": :role must be a WAI-ARIA role name" (:message e)))
      (is (re-find #"did you mean \"button\"" (:message e)))
      (is (= 2 (:line e)) "the element's def-site line")))
  (testing "a blank name"
    (let [e (first (:errors (load-identity {:role "button" :name ""})))]
      (is (= :intent/invalid-name (:type e)))
      (is (= 2 (:line e))))))

;; -----------------------------------------------------------------------------
;; :landmark (sl-snuc, stage 2 sitting ruling S11)
;; -----------------------------------------------------------------------------

(defn- load-one [filename content]
  (let [dir (create-temp-intents-dir {filename content})]
    (try (loader/load-all-intents (str dir))
         (finally (cleanup-temp-dir dir)))))

(deftest landmark-names-one-of-the-regions-own-elements
  (testing "a keyword, a set, and none — all legal; the region carries it as a set or nil"
    (let [result (load-one "editor.edn"
                           "{:intent \"Editor\"\n :location {:web {:path \"/editor\"}}\n :landmark :publish\n :elements {:publish {:bindings {:web {:css \"button\"}}}}}")]
      (is (:ok result) (pr-str (:errors result)))
      (is (= #{:publish} (loader/get-landmark (:ok result) "Editor")))
      (is (= #{:publish} (:landmark (loader/get-region (:ok result) "Editor")))))
    (let [result (load-one "editor.edn"
                           "{:intent \"Editor\"\n :landmark #{:publish :title}\n :elements {:publish {:bindings {:web {:css \"button\"}}}\n            :title {:bindings {:web {:css \"h1\"}}}}}")]
      (is (:ok result) "a region with no :location may carry a landmark (an error notice)")
      (is (= #{:publish :title} (loader/get-landmark (:ok result) "Editor"))))
    (let [result (load-one "editor.edn" "{:intent \"Editor\"\n :elements {:publish {:bindings {:web {:css \"button\"}}}}}")]
      (is (nil? (loader/get-landmark (:ok result) "Editor")))))
  (testing "an unknown element is a load error with the file and the entry's line"
    (let [{:keys [errors]} (load-one "editor.edn"
                                     "{:intent \"Editor\"\n :location {:web {:path \"/editor\"}}\n :landmark #{:publsh}\n :elements {:publish {:bindings {:web {:css \"button\"}}}}}")
          [e] errors]
      (is (= 1 (count errors)))
      (is (= :intent/unknown-landmark (:type e)))
      (is (= :publsh (:landmark e)))
      (is (= 3 (:line e)) "a set has its own line")
      (is (re-find #"editor\.edn$" (:path e)))
      (is (re-find #"names :publsh, which is not one of its elements \(declared: \[:publish\]\)" (:message e)))))
  (testing "a :collections entry may not be a landmark (Q2)"
    (let [{:keys [errors]} (load-one "home.edn"
                                     "{:intent \"Home\"\n :location {:web {:path \"/\"}}\n :landmark :previews\n :elements {:banner {:bindings {:web {:css \".banner\"}}}}\n :collections {:previews {:intent \"Preview\" :selector {:web {:css \".preview\"}}}}}")
          [e] errors]
      (is (= [:intent/unknown-landmark] (mapv :type errors)))
      (is (re-find #"it is a collection, and a collection is a count whose zero is a legitimate state" (:message e)))))
  (testing "a :collection true element may be one"
    (let [result (load-one "home.edn"
                           "{:intent \"Home\"\n :landmark :tags\n :elements {:tags {:collection true :bindings {:web {:css \".tag\"}}}}}")]
      (is (:ok result) (pr-str (:errors result)))))
  (testing "a bad shape"
    (let [{:keys [errors]} (load-one "editor.edn"
                                     "{:intent \"Editor\"\n :landmark \"publish\"\n :elements {:publish {:bindings {:web {:css \"button\"}}}}}")]
      (is (= [:intent/invalid-landmark] (mapv :type errors)))
      (is (re-find #"must be one of its element keywords or a non-empty set of them" (:message (first errors)))))
    (let [{:keys [errors]} (load-one "editor.edn"
                                     "{:intent \"Editor\"\n :landmark #{}\n :elements {:publish {:bindings {:web {:css \"button\"}}}}}")]
      (is (= [:intent/invalid-landmark] (mapv :type errors))))))

;; -----------------------------------------------------------------------------
;; sl-nldc (Warden 0.5.8): element kinds in a collection-owning intent are
;; checked at load, as the boundary's are
;; -----------------------------------------------------------------------------

(defn- load-with [feed-elements]
  (let [dir (create-temp-intents-dir
             {"feed.edn" (pr-str {:intent "Feed"
                                  :elements feed-elements
                                  :collections {:posts {:intent "Post" :cardinality :many}}})
              "post.edn" (pr-str {:intent "Post"
                                  :root {:web {:css "article.post"}}
                                  :elements {:title {:bindings {:web {:css "h2"}}}}})
              "plain.edn" (pr-str {:intent "Plain"
                                   :elements {:more {:bindings {:web "text=Load more"}}
                                              :kw {:bindings {:web :submit}}}})})]
    (try (loader/load-all-intents (str dir))
         (finally (cleanup-temp-dir dir)))))

(deftest a-string-or-keyword-element-in-a-collection-owning-intent-is-a-load-error
  (doseq [[what binding] [["a string" "text=Load more"] ["a keyword" :submit]]]
    (testing what
      (let [{:keys [errors ok]} (load-with {:more {:bindings {:web binding}}})
            e (first errors)]
        (is (nil? ok))
        (is (= :intent/element-locator-unsupported (:type e)))
        (is (= ["Feed" "more"] [(:intent e) (name (:element e))]))
        (is (str/includes? (:message e) "Feed.more"))
        (is (str/ends-with? (str (get-in e [:def-site :file])) "feed.edn") "the def-site names the file")
        (is (pos-int? (get-in e [:def-site :line])) "and the element's line")))))

(deftest css-and-xpath-elements-load-and-intents-without-collections-take-any-kind
  (let [{:keys [errors ok]} (load-with {:a {:bindings {:web {:css ".a"}}}
                                        :b {:bindings {:web {:xpath "//b"}}}
                                        :c {:bindings {:web {:testid "c"}}}})]
    (is (nil? errors) (pr-str errors))
    (is (some? ok) "Plain's string and keyword bindings load: Plain declares no collections")))

(deftest a-hash-routed-location-path-is-refused-naming-the-hash-route
  ;; sl-v3ef: "/#/article/:slug" would load clean and never match — the
  ;; part after # is the URL fragment, which no region match reads
  (let [path "/#/article/:slug"
        dir (create-temp-intents-dir
             {"x.edn" (pr-str {:intent "X" :location {:web {:path path}}
                               :elements {:t {:bindings {:web {:css "h1"}}}}})})]
    (try
      (let [err (first (:errors (loader/load-all-intents (str dir))))]
        (is (= :intent/invalid-location (:type err)))
        (is (re-find #"uses a hash route \(#\): hash-routed addresses are not supported yet" (str (:message err))))
        (is (re-find #"sl-tspr" (str (:message err))))
        (is (.contains ^String (str (:message err)) (pr-str path))))
      (finally
        (cleanup-temp-dir dir)))))

;; -----------------------------------------------------------------------------
;; sl-9y56 (Warden pass 3, A42): shapes that silently disabled what they declared
;; -----------------------------------------------------------------------------

(deftest an-unknown-key-is-refused-at-every-level
  (doseq [[label text key-path msg]
          [[":rol / :nmae — no identity check ever ran"
            "{:intent \"Login\"\n :elements {:submit {:bindings {:web {:css \"b\"}}\n                   :rol \"button\"}}}"
            [:elements :submit :rol] "[:elements :submit] has unknown key :rol — [:elements :submit] takes"]
           [":landmarks — the page dropped to address-only recognition"
            "{:intent \"Login\"\n :landmarks :submit\n :elements {:submit {:bindings {:web {:css \"b\"}}}}}"
            [:landmarks] "did you mean :landmark?"]
           [":locaton"
            "{:intent \"Login\"\n :locaton {:web {:path \"/login\"}}\n :elements {:submit {:bindings {:web {:css \"b\"}}}}}"
            [:locaton] "did you mean :location?"]
           ["a :location binding's :pth"
            "{:intent \"Login\"\n :location {:web {:pth \"/login\"}}\n :elements {:submit {:bindings {:web {:css \"b\"}}}}}"
            [:location :web :pth] "did you mean :path?"]
           ["a collection's :cardinalty"
            "{:intent \"Feed\"\n :elements {}\n :collections {:post {:intent \"Post\" :cardinalty :many}}}"
            [:collections :post :cardinalty] "did you mean :cardinality?"]]]
    (testing label
      (let [{:keys [errors]} (load-one "x.edn" text)
            es (filter #(= :intent/unknown-key (:type %)) errors)]
        (is (= [key-path] (mapv :key-path es)) (pr-str errors))
        (is (str/includes? (str (:message (first es))) msg) (:message (first es))))))
  (testing "the element's own line"
    (let [{:keys [errors]} (load-one "x.edn" "{:intent \"Login\"\n :elements {:email {:bindings {:web {:css \"e\"}}}\n            :submit {:bindings {:web {:css \"b\"}} :nmae \"Go\"}}}")]
      (is (= 3 (:line (first errors))) (pr-str errors)))))

(deftest a-second-top-level-form-is-refused
  (let [{:keys [errors]} (load-one "x.edn" "{:intent \"Login\" :elements {:submit {:bindings {:web {:css \"b\"}}}}}\n\n{:intent \"Signup\" :elements {:go {:bindings {:web {:css \"g\"}}}}}")]
    (is (= [:intent/more-than-one-form] (mapv :type errors)))
    (is (= 3 (:line (first errors))))
    (is (str/includes? (:message (first errors)) "the second starts at line 3 — an intent file is one map")))
  (testing "comments, whitespace and #_ after the map are not a form"
    (is (:ok (load-one "x.edn" "{:intent \"Login\" :elements {:submit {:bindings {:web {:css \"b\"}}}}}\n;; done\n#_{:draft 1}\n")))))

(deftest every-intent-s-locator-kind-is-checked
  (let [{:keys [errors]} (load-one "x.edn" "{:intent \"Login\"\n :elements {:submit {:bindings {:web {:csss \"#go\"}}}}}")]
    (is (= [:intent/element-locator-invalid] (mapv :type errors)) (pr-str errors))
    (is (str/includes? (:message (first errors)) "Login.submit's :web binding {:csss \"#go\"} is not a locator"))
    (is (str/ends-with? (str (get-in (first errors) [:def-site :file])) "x.edn")))
  (testing "every kind the browser path resolves, a string, and a :shape-only element pass"
    (is (:ok (load-one "x.edn" (str "{:intent \"Login\" :elements {"
                                    ":a {:bindings {:web {:css \"a\"}}} :b {:bindings {:web {:xpath \"//b\"}}}"
                                    " :c {:bindings {:web {:testid \"c\"}}} :d {:bindings {:web \"#d\"}}"
                                    " :e {:bindings {:web {}} :shape \"e=(\\\\d+)\"}}}"))))))

(deftest a-path-that-could-never-match-is-refused-with-how-to-write-it
  (doseq [[p advice] [["/a/<slug>" "a parameter here is a whole segment, \":name\""]
                      ["/a/[id]" "a parameter here is a whole segment"]
                      ["/a/$id" "a parameter here is a whole segment"]
                      ["/a b" "write it percent-encoded (\"a%20b\")"]]]
    (testing p
      (let [{:keys [errors]} (load-one "x.edn" (str "{:intent \"A\" :location {:web {:path " (pr-str p) "}}"
                                                    " :elements {:x {:bindings {:web {:css \"x\"}}}}}"))]
        (is (= [:intent/invalid-location] (mapv :type errors)) (pr-str errors))
        (is (str/includes? (:message (first errors)) advice) (:message (first errors))))))
  (testing "a colon inside a segment is a literal real paths carry"
    (is (:ok (load-one "x.edn" "{:intent \"A\" :location {:web {:path \"/wiki/Help:Contents\"}} :elements {:x {:bindings {:web {:css \"x\"}}}}}")))))

(deftest a-landmark-with-no-locator-is-refused
  (let [{:keys [errors]} (load-one "x.edn" "{:intent \"Tok\"\n :landmark :tok\n :elements {:tok {:bindings {:web {}} :shape \"t=(\\\\d+)\"}}}")]
    (is (= [:intent/unseeable-landmark] (mapv :type errors)) (pr-str errors))
    (is (str/includes? (:message (first errors)) ":landmark names :tok, which has no locator"))))

(deftest every-intent-directory-on-disk-still-loads
  (let [dirs (->> (concat (fs/glob "examples" "**/glossary/intents")
                          (fs/glob "../shiftlefter-proofs" "*/sl/glossary/intents")
                          (fs/glob "test" "**/glossary/intents"))
                  (map str) distinct)]
    (is (<= 8 (count dirs)) (str "the sweep found " (count dirs) " directories"))
    (doseq [d dirs]
      (testing d
        (let [r (loader/load-all-intents d)]
          (is (not-any? #(#{:intent/unknown-key :intent/more-than-one-form :intent/element-locator-invalid
                            :intent/unseeable-landmark :intent/invalid-location}
                          (:type %))
                        (:errors r))
              (pr-str (:errors r))))))))
