(ns shiftlefter.intent.resolve-test
  (:require [clojure.test :refer [deftest is testing]]
            [shiftlefter.intent.resolve :as resolve]
            [shiftlefter.intent.loader :as loader]
            [babashka.fs :as fs]))

;; -----------------------------------------------------------------------------
;; Parsing Tests
;; -----------------------------------------------------------------------------

;; Parser output shape (sl-tl9): {:intent <name> :path [{:name :index} ...] :raw}.
;; Flat refs are a single-segment path; nested refs carry collection hops.

(defn- only-seg
  "The sole segment of a flat reference's parsed :path."
  [result]
  (-> result :ok :path first))

(deftest parse-basic-reference
  (let [result (resolve/parse-intent-ref "Login.submit")]
    (is (:ok result))
    (is (= "Login" (-> result :ok :intent)))
    (is (= [{:name "submit" :index nil}] (-> result :ok :path)))
    (is (= "Login.submit" (-> result :ok :raw)))))

(deftest parse-reference-with-positive-index
  (testing "Index 1"
    (let [result (resolve/parse-intent-ref "Login.submit[1]")]
      (is (:ok result))
      (is (= 1 (:index (only-seg result))))))

  (testing "Large index"
    (let [result (resolve/parse-intent-ref "Grades.assignment[999]")]
      (is (:ok result))
      (is (= 999 (:index (only-seg result))))))

  (testing "Index 0 is refused at parse (sl-zg4q, Chair section G — a deliberate change of this pin:
            it parsed and was refused only at the look, where `should not see` read it as absence)"
    (let [result (resolve/parse-intent-ref "Test.item[0]")]
      (is (nil? (:ok result)))
      (is (= :intent/zero-index (-> result :error :type))))))

(deftest parse-reference-with-negative-index
  (testing "Index -1 (last)"
    (let [result (resolve/parse-intent-ref "Login.item[-1]")]
      (is (:ok result))
      (is (= -1 (:index (only-seg result))))))

  (testing "Index -2 (second from last)"
    (let [result (resolve/parse-intent-ref "Login.item[-2]")]
      (is (:ok result))
      (is (= -2 (:index (only-seg result)))))))

(deftest parse-reference-with-wildcard
  (let [result (resolve/parse-intent-ref "Grades.assignment[*]")]
    (is (:ok result))
    (is (= :all (:index (only-seg result))))))

(deftest parse-nested-reference
  (testing "Collection hops + element, with a mid-path index"
    (let [result (resolve/parse-intent-ref "Bookmarks.tweet[2].quoted.author")]
      (is (:ok result))
      (is (= "Bookmarks" (-> result :ok :intent)))
      (is (= [{:name "tweet" :index 2}
              {:name "quoted" :index nil}
              {:name "author" :index nil}]
             (-> result :ok :path)))))

  (testing "Terminal collection reference (Nth instance)"
    (let [result (resolve/parse-intent-ref "Bookmarks.tweet[2]")]
      (is (:ok result))
      (is (= [{:name "tweet" :index 2}] (-> result :ok :path)))))

  (testing "Single [*] anywhere in the path is allowed"
    (is (:ok (resolve/parse-intent-ref "Bookmarks.tweet[*].author")))
    (is (:ok (resolve/parse-intent-ref "Bookmarks.tweet[*]")))))

(deftest reject-multiple-wildcards
  (testing "More than one [*] is the single-[*] MVP boundary error"
    (let [result (resolve/parse-intent-ref "Grid.row[*].cell[*].value")]
      (is (:error result))
      (is (= :intent/multiple-wildcards (-> result :error :type))))))

(deftest parse-valid-naming-variants
  (testing "Multi-word PascalCase intent"
    (let [result (resolve/parse-intent-ref "FrequentlyBoughtTogether.item")]
      (is (:ok result))
      (is (= "FrequentlyBoughtTogether" (-> result :ok :intent)))))

  (testing "Intent with numbers"
    (let [result (resolve/parse-intent-ref "Page2.submit")]
      (is (:ok result))
      (is (= "Page2" (-> result :ok :intent)))))

  (testing "Element with hyphens"
    (let [result (resolve/parse-intent-ref "Login.submit-button")]
      (is (:ok result))
      (is (= "submit-button" (:name (only-seg result))))))

  (testing "Element with underscores"
    (let [result (resolve/parse-intent-ref "Login.submit_btn")]
      (is (:ok result))
      (is (= "submit_btn" (:name (only-seg result))))))

  (testing "Element with numbers"
    (let [result (resolve/parse-intent-ref "Login.field2")]
      (is (:ok result))
      (is (= "field2" (:name (only-seg result))))))

  (testing "Intent with hyphen"
    (let [result (resolve/parse-intent-ref "Buy-Box.submit")]
      (is (:ok result))
      (is (= "Buy-Box" (-> result :ok :intent)))))

  (testing "Intent with underscore"
    (let [result (resolve/parse-intent-ref "Buy_Box.submit")]
      (is (:ok result))
      (is (= "Buy_Box" (-> result :ok :intent))))))

;; -----------------------------------------------------------------------------
;; Parse Rejection Tests
;; -----------------------------------------------------------------------------

(deftest reject-lowercase-intent
  (let [result (resolve/parse-intent-ref "login.submit")]
    (is (:error result))
    (is (= :intent/invalid-reference (-> result :error :type)))))

(deftest reject-uppercase-element
  (let [result (resolve/parse-intent-ref "Login.Submit")]
    (is (:error result))
    (is (= :intent/invalid-reference (-> result :error :type)))))

(deftest reject-no-element
  (let [result (resolve/parse-intent-ref "Login")]
    (is (:error result))
    (is (= :intent/invalid-reference (-> result :error :type)))))

(deftest reject-no-intent
  (let [result (resolve/parse-intent-ref ".submit")]
    (is (:error result))
    (is (= :intent/invalid-reference (-> result :error :type)))))

(deftest reject-empty-index
  (let [result (resolve/parse-intent-ref "Login.submit[]")]
    (is (:error result))
    (is (= :intent/invalid-reference (-> result :error :type)))))

(deftest reject-non-numeric-index
  (let [result (resolve/parse-intent-ref "Login.submit[abc]")]
    (is (:error result))
    (is (= :intent/invalid-reference (-> result :error :type)))))

(deftest reject-raw-edn
  (testing "Map locator should not parse as intent ref"
    (let [result (resolve/parse-intent-ref "{:css \"#submit\"}")]
      (is (:error result)))))

(deftest reject-empty-string
  (let [result (resolve/parse-intent-ref "")]
    (is (:error result))))

(deftest reject-whitespace
  (let [result (resolve/parse-intent-ref "  ")]
    (is (:error result))))

;; -----------------------------------------------------------------------------
;; intent-ref? Detection
;; -----------------------------------------------------------------------------

(deftest intent-ref-detection
  (testing "Intent references"
    (is (resolve/intent-ref? "Login.submit"))
    (is (resolve/intent-ref? "Login.submit[1]")))

  (testing "Raw EDN (not intent refs)"
    (is (not (resolve/intent-ref? "{:css \"#foo\"}")))
    (is (not (resolve/intent-ref? "{:id \"login\"}"))))

  (testing "Edge cases"
    (is (not (resolve/intent-ref? "")))
    (is (not (resolve/intent-ref? nil)))
    (is (not (resolve/intent-ref? "   ")))))

;; -----------------------------------------------------------------------------
;; Indexing is NOT applied at resolution (sl-nrv)
;; -----------------------------------------------------------------------------
;;
;; The resolver returns the BASE binding for every reference, regardless of
;; index. Index application moved to the browser boundary (the Nth *match* via
;; `IBrowser/query-all` — see shiftlefter.browser.intent-test), which is also
;; the fix for the latent `:nth-child` bug. These tests pin that contract: the
;; resolver never rewrites the selector.

(deftest css-index-not-applied-at-resolution
  (let [intents {:lookup {["Test" "item"] {:bindings {:web {:css ".item"}}}}}]
    (testing "positive index returns the base selector (no :nth-child)"
      (is (= {:css ".item"} (:ok (resolve/resolve-intent-string intents "Test.item[1]" :web))))
      (is (= {:css ".item"} (:ok (resolve/resolve-intent-string intents "Test.item[5]" :web)))))
    (testing "negative index returns the base selector (no :nth-last-child)"
      (is (= {:css ".item"} (:ok (resolve/resolve-intent-string intents "Test.item[-1]" :web))))
      (is (= {:css ".item"} (:ok (resolve/resolve-intent-string intents "Test.item[-2]" :web)))))
    (testing "wildcard and no-index also return the base selector"
      (is (= {:css ".item"} (:ok (resolve/resolve-intent-string intents "Test.item[*]" :web))))
      (is (= {:css ".item"} (:ok (resolve/resolve-intent-string intents "Test.item" :web)))))))

(deftest xpath-index-not-applied-at-resolution
  (let [intents {:lookup {["Test" "item"] {:bindings {:web {:xpath "//div[@class='item']"}}}}}
        base {:xpath "//div[@class='item']"}]
    (is (= base (:ok (resolve/resolve-intent-string intents "Test.item[1]" :web))))
    (is (= base (:ok (resolve/resolve-intent-string intents "Test.item[-1]" :web))))
    (is (= base (:ok (resolve/resolve-intent-string intents "Test.item[-2]" :web))))
    (is (= base (:ok (resolve/resolve-intent-string intents "Test.item[*]" :web))))
    (is (= base (:ok (resolve/resolve-intent-string intents "Test.item" :web))))))

;; -----------------------------------------------------------------------------
;; Resolution Error Cases
;; -----------------------------------------------------------------------------

(deftest resolve-unknown-intent
  (let [intents {:lookup {}}
        result (resolve/resolve-intent-string intents "Unknown.submit" :web)]
    (is (:error result))
    (is (= :intent/unknown-element (-> result :error :type)))))

(deftest resolve-unknown-element
  (let [intents {:lookup {["Login" "submit"] {:bindings {:web {:css "#s"}}}}}
        result (resolve/resolve-intent-string intents "Login.unknown" :web)]
    (is (:error result))
    (is (= :intent/unknown-element (-> result :error :type)))))

(deftest resolve-missing-interface-binding
  (let [intents {:lookup {["Login" "submit"] {:bindings {:web {:css "#s"}}}}}
        result (resolve/resolve-intent-string intents "Login.submit" :mobile)]
    (is (:error result))
    (is (= :intent/no-binding-for-interface (-> result :error :type)))))

;; -----------------------------------------------------------------------------
;; Full Integration with Loader
;; -----------------------------------------------------------------------------

(defn- create-temp-intents-dir [files]
  (let [dir (fs/create-temp-dir {:prefix "intents-resolve-test-"})]
    (doseq [[filename content] files]
      (spit (fs/file dir filename) content))
    dir))

(defn- cleanup-temp-dir [dir]
  (fs/delete-tree dir))

(deftest full-integration-test
  (let [dir (create-temp-intents-dir
             {"login.edn"
              (pr-str {:intent "Login"
                       :elements
                       {:email {:bindings {:web {:css "#email"}
                                           :mobile {:accessibility-id "email-field"}}}
                        :submit {:bindings {:web {:css "button.submit"}}}}})})]
    (try
      (let [load-result (loader/load-all-intents (str dir))]
        (is (:ok load-result) "Should load successfully")
        (let [intents (:ok load-result)]

          (testing "Basic resolution"
            (let [result (resolve/resolve-intent-string intents "Login.email" :web)]
              (is (= {:css "#email"} (:ok result)))))

          (testing "Mobile interface"
            (let [result (resolve/resolve-intent-string intents "Login.email" :mobile)]
              (is (= {:accessibility-id "email-field"} (:ok result)))))

          (testing "With index — base binding (index applied at browser boundary)"
            (let [result (resolve/resolve-intent-string intents "Login.submit[2]" :web)]
              (is (= {:css "button.submit"} (:ok result)))))))
      (finally
        (cleanup-temp-dir dir)))))

;; -----------------------------------------------------------------------------
;; Named locations (sl-3jr4)
;; -----------------------------------------------------------------------------

(deftest location-ref-classifier
  (testing "Bare PascalCase tokens are refs (sl-iseq: bare = ref)"
    (is (resolve/location-ref? "Feed"))
    (is (resolve/location-ref? "Login"))
    (is (resolve/location-ref? "BuyBox2"))
    (is (resolve/location-ref? "Feed.x")
        "dotted bare tokens bind as ref shapes so resolution can give a
         did-you-mean instead of a no-step-binds error")
    (is (resolve/location-ref? "Login.submit")))
  (testing "Quoted values and URL shapes are literals (quoted = literal, always)"
    (is (not (resolve/location-ref? "'Feed'")))
    (is (not (resolve/location-ref? "'http://h/feed'")))
    (is (not (resolve/location-ref? "http://localhost:9092/feed")))
    (is (not (resolve/location-ref? "https://example.com/login")))
    (is (not (resolve/location-ref? "/login")))
    (is (not (resolve/location-ref? "example.com")))
    (is (not (resolve/location-ref? "about:blank")))
    (is (not (resolve/location-ref? "login")))
    (is (not (resolve/location-ref? "{:css \"#a\"}")))
    (is (not (resolve/location-ref? "")))
    (is (not (resolve/location-ref? nil)))))

(defn- location-fixture-intents []
  (let [dir (create-temp-intents-dir
             {"feed.edn"
              (pr-str {:intent "Feed"
                       :location {:web {:path "/feed"}}
                       :elements {:title {:bindings {:web {:css "h1"}}}}})
              "card.edn"
              (pr-str {:intent "ProductCard"
                       :elements {:price {:bindings {:web {:css ".price"}}}}})
              "stub.edn"
              (pr-str {:intent "Stub"
                       :location {:web {}}
                       :elements {:x {:bindings {:web {:css ".x"}}}}})})]
    (try
      (:ok (loader/load-all-intents (str dir)))
      (finally
        (cleanup-temp-dir dir)))))

(deftest resolve-location-happy-path
  (let [intents (location-fixture-intents)]
    (testing "base-url + path, exactly one slash at the join"
      (is (= "http://localhost:9092/feed"
             (:ok (resolve/resolve-location intents "Feed" :web
                                            "http://localhost:9092"))))
      (is (= "http://localhost:9092/feed"
             (:ok (resolve/resolve-location intents "Feed" :web
                                            "http://localhost:9092/")))
          "trailing slash on base-url is trimmed"))))

(defn- parametric-fixture-intents []
  ;; sl-ltlf: Article at a parametric path, Docs under a splat, Feed literal.
  (let [dir (create-temp-intents-dir
             {"article.edn"
              (pr-str {:intent "Article"
                       :location {:web {:path "/article/:slug"}}
                       :elements {:title {:bindings {:web {:css "h1"}}}}})
              "docs.edn"
              (pr-str {:intent "Docs"
                       :location {:web {:path "/docs/*"}}
                       :elements {:body {:bindings {:web {:css "main"}}}}})
              "feed.edn"
              (pr-str {:intent "Feed"
                       :location {:web {:path "/feed"}}
                       :elements {:title {:bindings {:web {:css "h1"}}}}})
              ;; sl-xk4v: the same two shapes written with a trailing slash.
              "guides.edn"
              (pr-str {:intent "Guides"
                       :location {:web {:path "/guides/*/"}}
                       :elements {:body {:bindings {:web {:css "main"}}}}})
              "post.edn"
              (pr-str {:intent "Post"
                       :location {:web {:path "/post/:slug/"}}
                       :elements {:title {:bindings {:web {:css "h1"}}}}})})]
    (try
      (:ok (loader/load-all-intents (str dir)))
      (finally
        (cleanup-temp-dir dir)))))

(deftest resolve-location-parametric-path-is-verbatim
  (testing "sl-ltlf: the 4-arity is byte-identical on a parametric path — base + the pattern,
            which is exactly what the region assertion hands region-match"
    (let [intents (parametric-fixture-intents)]
      (is (= "http://h/article/:slug"
             (:ok (resolve/resolve-location intents "Article" :web "http://h"))))
      (is (= "http://h/docs/*"
             (:ok (resolve/resolve-location intents "Docs" :web "http://h/")))))))

(deftest resolve-location-with-params-fills-the-pattern
  (let [intents (parametric-fixture-intents)]
    (testing "the rider: :name segments filled from a keyword-keyed map, VERBATIM (confirmed call b)"
      (is (= "http://h/article/How-to-7e5c5b7e"
             (:ok (resolve/resolve-location-with-params
                   intents "Article" :web "http://h" {:slug "How-to-7e5c5b7e"}))))
      (is (= "http://h/article/a b"
             (:ok (resolve/resolve-location-with-params
                   intents "Article" :web "http://h/" {:slug "a b"})))
          "no percent-encoding — the caller's job, and the base-url's trailing slash is still trimmed")
      (is (= "http://h/article/42"
             (:ok (resolve/resolve-location-with-params intents "Article" :web "http://h" {:slug 42})))
          "non-strings go through str"))
    (testing "an unfilled :name is :intent/unfilled-path-params naming it"
      (let [{:keys [error]} (resolve/resolve-location-with-params intents "Article" :web "http://h" {})]
        (is (= :intent/unfilled-path-params (:type error)))
        (is (= [:slug] (:missing error)))
        (is (= "/article/:slug" (:path error)))
        (is (= "Article" (:intent error)))
        (is (re-find #"unfilled parameter :slug" (:message error)))))
    (testing "a literal path passes through the same join; extra params are ignored"
      (is (= "http://h/feed"
             (:ok (resolve/resolve-location-with-params intents "Feed" :web "http://h" {:slug "x"})))))
    (testing "a trailing splat takes :* when given, else is dropped (the region root)"
      (is (= "http://h/docs/guide/intro"
             (:ok (resolve/resolve-location-with-params intents "Docs" :web "http://h" {:* "guide/intro"}))))
      (is (= "http://h/docs"
             (:ok (resolve/resolve-location-with-params intents "Docs" :web "http://h" {})))))
    (testing "sl-xk4v: a slash-terminated splat fills like a bare one, its trailing slash kept"
      (is (= "http://h/guides/guide/"
             (:ok (resolve/resolve-location-with-params intents "Guides" :web "http://h" {:* "guide"}))))
      (is (= "http://h/guides/"
             (:ok (resolve/resolve-location-with-params intents "Guides" :web "http://h" {})))))
    (testing "sl-xk4v: a :name parameter before a trailing slash"
      (is (= "http://h/post/hello/"
             (:ok (resolve/resolve-location-with-params intents "Post" :web "http://h" {:slug "hello"})))))
    (testing "the 4-arity's errors come through unchanged"
      (is (= :intent/unknown-intent
             (-> (resolve/resolve-location-with-params intents "Nope" :web "http://h" {}) :error :type)))
      (is (= :intent/missing-base-url
             (-> (resolve/resolve-location-with-params intents "Article" :web nil {:slug "x"}) :error :type))))))

(deftest validate-location-static-navigation-opt
  (let [intents (parametric-fixture-intents)]
    (testing "without the opt a parametric path is a valid location (the region assertion's read)"
      (is (nil? (resolve/validate-location-static intents "Article" :web)))
      (is (nil? (resolve/validate-location-static intents "Article" :web {:navigation? false}))))
    (testing "with {:navigation? true} it is :parametric-path, naming the parameter and the affordance route"
      (let [e (resolve/validate-location-static intents "Article" :web {:navigation? true})]
        (is (= :parametric-path (:type e)))
        (is (= [:slug] (:params e)))
        (is (= "/article/:slug" (:path e)))
        (is (re-find #"has parameter :slug that nothing fills" (:message e)))
        (is (re-find #"by affordance" (:message e)))
        (is (re-find #"'should be on Article' still asserts the region" (:message e))))
      (is (re-find #"ends in a splat" (:message (resolve/validate-location-static intents "Docs" :web {:navigation? true})))))
    (testing "a literal path is valid either way; the older failures come first"
      (is (nil? (resolve/validate-location-static intents "Feed" :web {:navigation? true})))
      (is (= :unknown-intent (:type (resolve/validate-location-static intents "Nope" :web {:navigation? true})))))))

(deftest resolve-location-errors
  (let [intents (location-fixture-intents)]
    (testing "unknown intent"
      (is (= :intent/unknown-intent
             (-> (resolve/resolve-location intents "Feeed" :web "http://h")
                 :error :type))))
    (testing "intent without :location"
      (is (= :intent/no-location
             (-> (resolve/resolve-location intents "ProductCard" :web "http://h")
                 :error :type))))
    (testing "no entry for the interface"
      (is (= :intent/no-location-for-interface
             (-> (resolve/resolve-location intents "Feed" :mobile "http://h")
                 :error :type))))
    (testing "binding present but :path absent (open-map guard, sl-4mv8)"
      (is (= :intent/no-location-for-interface
             (-> (resolve/resolve-location intents "Stub" :web "http://h")
                 :error :type))))
    (testing "missing base-url names the config path"
      (let [r (resolve/resolve-location intents "Feed" :web nil)]
        (is (= :intent/missing-base-url (-> r :error :type)))
        (is (.contains ^String (-> r :error :message) ":base-url")))
      (is (= :intent/missing-base-url
             (-> (resolve/resolve-location intents "Feed" :web "  ")
                 :error :type))))))

(deftest validate-location-static-check
  (let [intents (location-fixture-intents)]
    (is (nil? (resolve/validate-location-static intents "Feed" :web)))
    (testing "typed errors (sl-q81m — callers key did-you-mean off :type)"
      (is (= :unknown-intent
             (:type (resolve/validate-location-static intents "Feeed" :web))))
      (is (= :no-location
             (:type (resolve/validate-location-static intents "ProductCard" :web))))
      (is (= :no-location-for-interface
             (:type (resolve/validate-location-static intents "Feed" :mobile))))
      (is (= :no-location-for-interface
             (:type (resolve/validate-location-static intents "Stub" :web)))))))

(deftest located-intents-candidates
  (let [intents (location-fixture-intents)]
    (is (= ["Feed"] (resolve/located-intents intents :web))
        "only intents with a :path for the interface are candidates")
    (is (= [] (resolve/located-intents intents :mobile)))))

;; sl-ectw: element segments read lowerCamel too (a shaped element's name
;; must be binding-legal, and binding names are lowerCamel).
(deftest accept-lower-camel-element-segment
  (let [result (resolve/parse-intent-ref "Reset.smsCode")]
    (is (:ok result))
    (is (= "smsCode" (-> result :ok :path first :name))))
  (is (:ok (resolve/parse-intent-ref "Bookmarks.tweet[2].quotedAuthor")))
  (is (= :intent/invalid-reference
         (-> (resolve/parse-intent-ref "Reset.SmsCode") :error :type))
      "an element still starts lowercase"))

;; -----------------------------------------------------------------------------
;; Two collection levels — the promised depth (sl-w4eq), static half
;; -----------------------------------------------------------------------------

(deftest two-level-path-validates-statically
  (let [dir (create-temp-intents-dir
             {"user_management.edn"
              (pr-str {:intent "UserManagement" :elements {}
                       :collections {:accounts {:intent "Account" :selector {:web {:css ".account"}} :cardinality :many}}})
              "account.edn"
              (pr-str {:intent "Account" :elements {:username {:bindings {:web {:css ".username"}}}}
                       :collections {:logins {:intent "Login" :selector {:web {:css ".login"}} :cardinality :many}}})
              "login.edn"
              (pr-str {:intent "Login" :elements {:ip {:bindings {:web {:css ".ip"}}}} :collections {}})})]
    (try
      (let [{:keys [ok errors]} (loader/load-all-intents (str dir))
            check (fn [s] (resolve/validate-path-static ok (:ok (resolve/parse-intent-ref s)) :web))]
        (is (nil? errors) "the three-intent glossary loads clean")
        (testing "an index under an index, then an element — and a post-index element — validate"
          (is (nil? (check "UserManagement.accounts[-1].logins[-1].ip")))
          (is (nil? (check "UserManagement.accounts[1].logins[*]")))
          (is (nil? (check "UserManagement.accounts[3].username"))))
        (testing "an element at the inner level cannot be descended through either"
          (is (= :element-has-children (:type (check "UserManagement.accounts[1].logins[1].ip.x"))))))
      (finally
        (cleanup-temp-dir dir)))))

(deftest an-index-too-large-for-a-long-is-refused-never-read-as-no-index
  ;; sl-nemg (b), Astra's sl-r4eg (Warden 0.5.8): parse-long answered nil,
  ;; the value an OMITTED index has, so a count took the whole collection.
  (doseq [ref ["Page.row[99999999999999999999]"
               "Page.row[-99999999999999999999]"
               "Page.row[9223372036854775808]"
               "Feed.post[99999999999999999999].author"]]
    (testing ref
      (let [{:keys [error ok]} (resolve/parse-intent-ref ref)]
        (is (nil? ok))
        (is (= :intent/invalid-reference (:type error)))
        (is (re-find #"an index must fit" (:message error))))))
  (testing "the largest long still parses"
    (is (= 9223372036854775807
           (-> (resolve/parse-intent-ref "Page.row[9223372036854775807]") :ok :path first :index)))))

(deftest a-zero-index-is-refused-at-parse-never-read-at-the-look
  ;; sl-zg4q (Chair, section G): [0] names no member; every spelling that
  ;; reads as zero is a malformed reference, so the dry run refuses it.
  (doseq [[ref written] [["Feed.post[0]" "0"]
                         ["Feed.post[-0]" "-0"]
                         ["Feed.post[00]" "00"]
                         ["Feed.post[0].author" "0"]
                         ["Feed.post[2].tag[0]" "0"]]]
    (testing ref
      (let [{:keys [error ok]} (resolve/parse-intent-ref ref)]
        (is (nil? ok))
        (is (= :intent/zero-index (:type error)))
        (is (= (str ref ": index [" written "] is invalid — intent indices are "
                    "1-based: [1] is the first, [-1] the last")
               (:message error))))))
  (testing "[1] and [-1] still parse, and carry no spelling"
    (is (= [{:name "post" :index 1}] (-> (resolve/parse-intent-ref "Feed.post[1]") :ok :path)))
    (is (= [{:name "post" :index -1}] (-> (resolve/parse-intent-ref "Feed.post[-1]") :ok :path)))))
