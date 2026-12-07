(ns shiftlefter.browser.url-match-test
  "Pins the ruled semantics of the two location-assertion frames (sl-q81m):
   region = path + fragment, query stripped, trailing slash normalized, host
   ignored; exactly = full URL required, structural query equality."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.browser.url-match :as um]))

;; -----------------------------------------------------------------------------
;; Parsing & normalization primitives
;; -----------------------------------------------------------------------------

(deftest parse-url-parts
  (testing "absolute URL splits into raw parts"
    (is (= {:scheme "http" :authority "localhost:9092" :path "/feed"
            :query "a=1&b=2" :fragment "top"}
           (:ok (um/parse-url "http://localhost:9092/feed?a=1&b=2#top")))))
  (testing "relative path-only forms parse"
    (is (= "/feed" (-> (um/parse-url "/feed") :ok :path)))
    (is (nil? (-> (um/parse-url "/feed") :ok :authority))))
  (testing "raw parts stay percent-encoded (no decoding — ruled deferral)"
    (is (= "q=a%20b" (-> (um/parse-url "/s?q=a%20b") :ok :query))))
  (testing "unparseable input is an error, not a throw"
    (is (= :url/unparseable (-> (um/parse-url "http://[bad") :error :type)))))

(deftest normalize-path-rules
  (is (= "/" (um/normalize-path nil)))
  (is (= "/" (um/normalize-path "")))
  (is (= "/" (um/normalize-path "/")))
  (is (= "/feed" (um/normalize-path "/feed")))
  (is (= "/feed" (um/normalize-path "/feed/")))
  (is (= "/feed" (um/normalize-path "/feed//"))))

(deftest query-multimap-rules
  (is (= {} (um/query-multimap nil)))
  (is (= {} (um/query-multimap "")))
  (is (= {"a" ["1"] "b" ["2"]} (um/query-multimap "a=1&b=2")))
  (is (= {"a" ["1" "2"]} (um/query-multimap "a=1&a=2")))
  (testing "flag keys and empty values are distinct"
    (is (= {"flag" [nil]} (um/query-multimap "flag")))
    (is (= {"flag" [""]} (um/query-multimap "flag=")))
    (is (not= (um/query-multimap "flag") (um/query-multimap "flag=")))))

;; -----------------------------------------------------------------------------
;; Region frame (AC 1) — each rule red/green
;; -----------------------------------------------------------------------------

;; -----------------------------------------------------------------------------
;; Path patterns (sl-ltlf): :name segments and a trailing * splat
;; -----------------------------------------------------------------------------

(deftest match-path-matrix
  (testing "literal patterns match as before: byte-equal segments, trailing slash insensitive"
    (is (= {} (um/match-path "/feed" "/feed")))
    (is (= {} (um/match-path "/feed" "/feed/")))
    (is (= {} (um/match-path "/feed/" "/feed")))
    (is (= {} (um/match-path "/" "/")))
    (is (= {} (um/match-path "" "/")))
    (is (nil? (um/match-path "/feed" "/feeds")))
    (is (nil? (um/match-path "/feed" "/feed/1")))
    (is (nil? (um/match-path "/feed/1" "/feed"))))
  (testing ":name matches exactly one NON-EMPTY segment and binds it"
    (is (= {:slug "How-to-7e5c5b7e"} (um/match-path "/article/:slug" "/article/How-to-7e5c5b7e")))
    (is (= {:slug "x"} (um/match-path "/article/:slug" "/article/x/")) "trailing slash on the actual")
    (is (nil? (um/match-path "/article/:slug" "/article")) "a missing segment is not a value")
    (is (nil? (um/match-path "/article/:slug" "/article//")) "an empty segment is not a value")
    (is (nil? (um/match-path "/article/:slug" "/article/a/b")) "two segments are not one")
    (is (nil? (um/match-path "/article/:slug" "/profile/x")) "the literal before it still has to match")
    (is (= {:user "u" :tab "favorites"} (um/match-path "/profile/:user/:tab" "/profile/u/favorites")))
    (is (= {:slug "x"} (um/match-path "/a/:slug/edit" "/a/x/edit")) "a literal after the parameter"))
  (testing "a trailing * matches the rest, ZERO or more segments (confirmed call a: /docs/* is on-region at /docs)"
    (is (= {:* ""} (um/match-path "/docs/*" "/docs")))
    (is (= {:* ""} (um/match-path "/docs/*" "/docs/")))
    (is (= {:* "a"} (um/match-path "/docs/*" "/docs/a")))
    (is (= {:* "a/b/c"} (um/match-path "/docs/*" "/docs/a/b/c/")))
    (is (nil? (um/match-path "/docs/*" "/doc")))
    (is (nil? (um/match-path "/docs/*" "/")))
    (is (= {:v "1" :* "x/y"} (um/match-path "/api/:v/*" "/api/1/x/y")) "parameter and splat together"))
  (testing "raw segments: no percent-decoding (the ruled deferral valve)"
    (is (nil? (um/match-path "/a%20b" "/a b")))
    (is (= {:slug "a%20b"} (um/match-path "/article/:slug" "/article/a%20b")))))

(deftest path-pattern-predicates
  (testing "parametric-path? and path-params read the grammar"
    (is (false? (um/parametric-path? "/feed")))
    (is (true? (um/parametric-path? "/article/:slug")))
    (is (true? (um/parametric-path? "/docs/*")))
    (is (= [] (um/path-params "/feed")))
    (is (= [:slug] (um/path-params "/article/:slug")))
    (is (= [:user :tab] (um/path-params "/profile/:user/:tab")))
    (is (= [:v] (um/path-params "/api/:v/*")) "the splat is not a named parameter"))
  (testing "valid-path-pattern? admits the two forms and literals"
    (doseq [p ["/" "/feed" "/article/:slug" "/profile/:user_name/:tab-2" "/docs/*" "/api/:v/*" "/a:b"]]
      (is (true? (um/valid-path-pattern? p)) p)))
  (testing "valid-path-pattern? refuses everything else — someone else's router grammar"
    (doseq [p ["/a/*/b" "/a/:" "/a/:slug?" "/a/(x)" "/a/{slug}" "/a/:1st" "/a/b*" "/a/:slug.json" "feed" "" nil 42
               ;; sl-v3ef (Chair 11-20): a hash route was admitted here and
               ;; could never match; refused until sl-tspr designs it
               "/#/feed"]]
      (is (false? (um/valid-path-pattern? p)) (pr-str p)))))

(deftest region-match-parametric-expectation
  (testing "sl-ltlf: a parametric expected path is one region; query still ignored, host still ignored"
    (is (nil? (um/region-match "http://h/article/:slug" "http://other/article/How-to?ref=feed")))
    (is (nil? (um/region-match "/docs/*" "http://h/docs/a/b?page=2")))
    (is (nil? (um/region-match "/docs/*#top" "http://h/docs/a/b#top")) "the fragment rides beside the pattern")
    (is (= :fragment (:reason (um/region-match "/docs/*" "http://h/docs/a/b#top=1"))) "…and must still agree, as today")
    (is (= :fragment (:reason (um/region-match "/docs/*#x" "http://h/docs/a")))))
  (testing "the mismatch names the pattern as the expected region"
    (let [m (um/region-match "http://h/article/:slug" "http://h/article")]
      (is (= :path (:reason m)))
      (is (= "/article/:slug" (:expected m)))
      (is (= "/article" (:actual m))))
    (is (= :path (:reason (um/region-match "/article/:slug" "http://h/profile/x")))))
  (testing "exact-match is untouched: a pattern is just characters there"
    (is (= :path (:reason (um/exact-match "http://h/article/:slug" "http://h/article/x"))))
    (is (nil? (um/exact-match "http://h/article/:slug" "http://h/article/:slug")))))

(deftest a-literal-region-is-an-address-never-a-pattern
  ;; sl-ryjr (2), the Chair 11-24: a quoted or captured location is matched
  ;; literally. The pattern grammar's one home is a declared :location :path.
  (testing "a `*` segment is the characters `*`"
    (is (= :path (:reason (um/region-match "/files/*" "http://h/files/x" {:literal? true}))))
    (is (= :path (:reason (um/region-match "/files/*" "http://h/files" {:literal? true}))))
    (is (nil? (um/region-match "/files/*" "http://h/files/*" {:literal? true}))))
  (testing "a `:name` segment is the characters `:name`"
    (is (= :path (:reason (um/region-match "http://h/users/:me" "http://h/users/bob" {:literal? true}))))
    (is (nil? (um/region-match "http://h/users/:me" "http://h/users/:me?x=1" {:literal? true}))))
  (testing "everything else about the region frame is unchanged"
    (is (nil? (um/region-match "/a/b/" "http://other/a/b?q=1" {:literal? true})) "trailing slash, host, query")
    (is (= :fragment (:reason (um/region-match "/a#x" "http://h/a#y" {:literal? true}))))
    (is (nil? (um/region-match "/a%7Cb" "http://h/a|b" {:literal? true})) "compared escaped (sl-u4nl)")
    (let [m (um/region-match "/files/*" "http://h/files/x" {:literal? true})]
      (is (= ["/files/*" "/files/x"] ((juxt :expected :actual) m)))
      (is (= (:message (um/region-match "/files/y" "http://h/files/x"))
             (str/replace (:message m) "/files/*" "/files/y")) "the same message")))
  (testing "without :literal? the declared reading stays (the bare ref, the matrix)"
    (is (nil? (um/region-match "/files/*" "http://h/files/x")))
    (is (nil? (um/region-match "/files/*" "http://h/files/x" nil)))))

(deftest region-query-stripped
  (testing "query is STATE, not region — green across query differences"
    (is (nil? (um/region-match "/search" "http://h/search?q=foo")))
    (is (nil? (um/region-match "/search?q=old" "http://h/search?q=new")))))

(deftest region-trailing-slash-normalized
  (is (nil? (um/region-match "/feed/" "http://h/feed")))
  (is (nil? (um/region-match "/feed" "http://h/feed/")))
  (is (nil? (um/region-match "/" "http://h"))))

(deftest region-host-ignored
  (testing "host-aware assertion is the named-base-urls future bead"
    (is (nil? (um/region-match "http://staging:1234/feed" "http://prod/feed")))))

(deftest region-path-mismatch-is-red
  (let [m (um/region-match "/feed" "http://h/login")]
    (is (= :path (:reason m)))
    (is (= "/feed" (:expected m)))
    (is (= "/login" (:actual m)))
    (is (.contains ^String (:message m) "/feed"))))

(deftest region-fragment-compared
  (testing "fragment KEPT so hash-routing SPAs get region assertions"
    (is (nil? (um/region-match "/app#/settings" "http://h/app#/settings")))
    (is (= :fragment (:reason (um/region-match "/app#/settings"
                                               "http://h/app#/profile"))))
    (testing "absent fragment == empty fragment"
      (is (nil? (um/region-match "/feed" "http://h/feed#"))))))

;; -----------------------------------------------------------------------------
;; Exactly frame (AC 2) — structural equality
;; -----------------------------------------------------------------------------

(def ^:private base "http://h:9092")

(deftest exactly-cross-key-reorder-passes
  (is (nil? (um/exact-match (str base "/p?a=1&b=2") (str base "/p?b=2&a=1")))))

(deftest exactly-value-change-fails
  (is (= :query (:reason (um/exact-match (str base "/p?a=1")
                                         (str base "/p?a=2"))))))

(deftest exactly-duplicate-key-reorder-fails
  (is (= :query (:reason (um/exact-match (str base "/p?a=1&a=2")
                                         (str base "/p?a=2&a=1")))))
  (testing "same duplicate-key order passes"
    (is (nil? (um/exact-match (str base "/p?a=1&a=2") (str base "/p?a=1&a=2"))))))

(deftest exactly-is-structural-not-substring
  (testing "path is exact — no trailing-slash normalization in this frame"
    (is (= :path (:reason (um/exact-match (str base "/p/") (str base "/p"))))))
  (testing "host and scheme are compared"
    (is (= :scheme-authority
           (:reason (um/exact-match "http://other/p" (str base "/p")))))))

(deftest exactly-requires-a-full-url
  (let [m (um/exact-match "/p?a=1" (str base "/p?a=1"))]
    (is (= :not-a-full-url (:reason m)))
    (is (.contains ^String (:message m) "full URL"))
    (is (.contains ^String (:message m) "should be on"))))

(deftest match-fns-never-throw-on-garbage
  (is (= :unparseable (:reason (um/region-match "http://[bad" "http://h/p"))))
  (is (= :unparseable (:reason (um/exact-match "http://h/p" "http://[worse")))))

;; -----------------------------------------------------------------------------
;; Literal resolution (sl-34ec): RFC 3986 relative resolution against :base-url
;; -----------------------------------------------------------------------------

(deftest resolve-literal-schemeless-forms
  (testing "root-relative path"
    (is (= "http://h:9092/login" (:ok (um/resolve-literal "/login" "http://h:9092")))))
  (testing "bare word — RFC empty-path merge gives …/Login"
    (is (= "http://h:9092/Login" (:ok (um/resolve-literal "Login" "http://h:9092"))))
    (is (= "http://h:9092/Login" (:ok (um/resolve-literal "Login" "http://h:9092/")))))
  (testing "base with a path: RFC merge semantics, not string concat"
    (is (= "http://h/app/Login" (:ok (um/resolve-literal "Login" "http://h/app/"))))
    (is (= "http://h/Login" (:ok (um/resolve-literal "Login" "http://h/app"))))
    (is (= "http://h/login" (:ok (um/resolve-literal "/login" "http://h/app/")))))
  (testing "query and fragment survive resolution"
    (is (= "http://h/login?a=1#top" (:ok (um/resolve-literal "/login?a=1#top" "http://h")))))
  (testing "'example.com' is a relative PATH under RFC 3986 — documented consequence"
    (is (= "http://h/example.com" (:ok (um/resolve-literal "example.com" "http://h"))))))

(deftest resolve-literal-absolute-passthrough
  (testing "scheme-ful literals pass through byte-identical, base irrelevant"
    (is (= "https://x.com/p?b=2" (:ok (um/resolve-literal "https://x.com/p?b=2" "http://h"))))
    (is (= "https://x.com/p" (:ok (um/resolve-literal "https://x.com/p" nil))))
    (is (= "about:blank" (:ok (um/resolve-literal "about:blank" "http://h"))))))

(deftest resolve-literal-missing-base-url
  (doseq [base [nil "" "  "]]
    (let [{:keys [error]} (um/resolve-literal "/login" base)]
      (is (= :intent/missing-base-url (:type error)))
      (testing "message states both exits (Chair requirement, sl-34ec)"
        (is (.contains ^String (:message error) "add :base-url"))
        (is (.contains ^String (:message error) "absolute URL"))))))

(deftest a-relative-literal-with-a-raw-character-resolves-against-the-base
  ;; sl-ryjr (1): the String overload of URI.resolve ran URI.create on the
  ;; RAW literal and threw IllegalArgumentException past the catch
  (is (= "http://h/search?q=a%7Cb" (:ok (um/resolve-literal "/search?q=a|b" "http://h"))))
  (is (= "http://h/app/a%5Bb%5D/c%5E%5C?x=%7By%7D#f%7Cg"
         (:ok (um/resolve-literal "a[b]/c^\\?x={y}#f|g" "http://h/app/"))))
  (is (= "http://h/a%7Cb" (:ok (um/resolve-literal "/a|b" "http://h/x"))))
  (testing "an absolute literal is still passed byte for byte, as the browser reported it"
    (is (= "http://h/s?q=a|b{c}^d" (:ok (um/resolve-literal "http://h/s?q=a|b{c}^d" "http://other")))))
  (testing "a base that does not parse is still its own error, never a Java throw"
    (is (= :intent/invalid-base-url (-> (um/resolve-literal "/p|q" "http://h/a b") :error :type))))
  (testing "a raw `^` or `\\` in a path is escaped for comparing, like `|`"
    (is (nil? (um/region-match "/a^b" "app://h/a^b")))
    (is (nil? (um/region-match "/a%5Eb" "http://h/a^b")))
    (is (nil? (um/region-match "/a\\b" "app://h/a\\b")))))

(deftest resolve-literal-unparseable-inputs
  (testing "unparseable literal keeps the parse-url error shape"
    (is (= :url/unparseable (-> (um/resolve-literal "http://[bad" "http://h") :error :type))))
  (testing "unparseable base-url is its own error — config truth, not literal's fault"
    (is (= :intent/invalid-base-url (-> (um/resolve-literal "/p" "http://[bad") :error :type)))))


(deftest a-hash-route-is-not-a-path-pattern
  ;; sl-v3ef: only the DECLARED :path refuses "#"; region-match on a live
  ;; address with a fragment is unchanged (the fragment is never read)
  (is (false? (um/valid-path-pattern? "/#/article/:slug")))
  (is (false? (um/valid-path-pattern? "/app#/x")))
  (is (true? (um/valid-path-pattern? "/article/:slug")))
  (testing "Tower's condition: a LITERAL address with a fragment (`should be on 'https://…/#/x'`)
            is untouched — only a declared :path is held to the pattern grammar"
    (is (nil? (um/region-match "https://h/#/x" "https://h/#/x")))
    (is (some? (um/region-match "https://h/#/x" "https://h/#/y")))))

;; -----------------------------------------------------------------------------
;; sl-u4nl: an address as a browser reports it (WHATWG-serialized), read by
;; java.net.URI after the few characters it refuses are percent-encoded
;; -----------------------------------------------------------------------------

(def ^:private templates
  {:path "http://h/a%sb" :query "http://h/a?q=%s" :fragment "http://h/a#x%sy"})

(defn- uri-ok? [s] (try (java.net.URI. ^String s) true (catch java.net.URISyntaxException _ false)))

(def ^:private whatwg-encoded
  "Printable ASCII the WHATWG serializer percent-encodes in each component
   of a special URL (§1.3: path, special-query, fragment percent-encode
   sets), so a browser never reports it raw there; `\\` in a special path
   is a separator (§4.4 path state step 1.1). `%` is handled apart."
  {:path #{\" \# \< \> \? \` \{ \}}
   :query #{\" \# \< \> \'}
   :fragment #{\" \< \> \`}})
;; sl-ryjr: `^` and `\\` left that path set. `^` joined WHATWG's path set
;; only in 2024, so a browser built before it reports it raw; `\\` is a
;; separator only in a SPECIAL path, and `app://h/a\\b` keeps it (Node's
;; URL, 11-25). Both are refused by URI in a path, so both are escaped.

(deftest the-escaped-sets-are-exactly-what-whatwg-leaves-raw-and-uri-refuses
  (doseq [[comp tmpl] templates
          c (map char (range 33 127))
          :when (not= c \%)
          :let [s (format tmpl (str c))]]
    (cond
      (contains? (get um/uri-rejected-raw comp) c)
      (do (is (not (uri-ok? s)) (str comp " " c ": URI refuses it raw"))
          (is (uri-ok? (um/escape-for-uri s)) (str comp " " c ": parses once escaped"))
          (is (= (format tmpl (format "%%%02X" (int c))) (um/escape-for-uri s)) (str comp " " c ": uppercase %XX")))

      (contains? (get whatwg-encoded comp) c)
      nil ; never reported raw here

      :else
      (do (is (uri-ok? s) (str comp " " c ": WHATWG leaves it raw and URI already reads it"))
          (is (= s (um/escape-for-uri s)) (str comp " " c ": left alone"))))))

(deftest a-percent-is-escaped-only-when-it-does-not-start-a-valid-escape
  (doseq [[in out] [["http://h/p%41" "http://h/p%41"]
                    ["http://h/p%4" "http://h/p%254"]
                    ["http://h/p%zz?x=%zz#f%zz" "http://h/p%25zz?x=%25zz#f%25zz"]
                    ["http://h/p%" "http://h/p%25"]
                    ["http://h/p%c3%a9" "http://h/p%c3%a9"]]]
    (is (= out (um/escape-for-uri in)) in)
    (is (:ok (um/parse-url in)) in)))

(deftest the-split-keeps-the-authority-and-reads-the-first-hash-and-question-mark
  (is (= "http://u@h:1/a%7Cb?q=a%7Cb?c#f%23g" (um/escape-for-uri "http://u@h:1/a|b?q=a|b?c#f#g")))
  (is (= "/admin%7C?q=%5E" (um/escape-for-uri "/admin|?q=^")) "a relative address, as a door joined to no base")
  (is (= "about:blank" (um/escape-for-uri "about:blank")) "an opaque address is untouched"))

(deftest the-addresses-chrome-reports-are-read-against-their-doors
  ;; the strings pinned live on both backends (address_report_live_e2e_test)
  (is (nil? (um/region-match "/feed" "http://127.0.0.1:1/feed?q=a|b{c}^d")) "the Warden's A09")
  (is (nil? (um/region-match "/p%zz" "http://127.0.0.1:1/p%zz?x=%zz")))
  (is (nil? (um/region-match "/a%7Cb[c]" "http://127.0.0.1:1/a%7Cb[c]")))
  (is (nil? (um/region-match "/f#x|y{z}^w" "http://127.0.0.1:1/f#x|y{z}^w")))
  (is (nil? (um/exact-match "http://h/q?x=a\\b`c[d]" "http://h/q?x=a\\b`c[d]")))
  (testing "nothing is decoded"
    (is (= :path (:reason (um/region-match "/pA" "http://h/p%41")))))
  (testing "the stated consequence: a raw | and its own %7C compare equal"
    (is (nil? (um/region-match "/a%7Cb" "http://h/a|b")))))

(deftest what-no-rule-fixes-is-still-unparseable-and-about-blank-is-on-no-region
  (is (= :unparseable (:reason (um/region-match "/feed" "http://h/feed?q=a b"))) "a raw space, never reported")
  (is (re-find #"q=a b" (:actual (um/region-match "/feed" "http://h/feed?q=a b"))) "named as given")
  (is (= :opaque (:reason (um/region-match "/" "about:blank"))))
  (is (= :opaque (:reason (um/region-match "/" "data:text/html,hi")))))

(deftest a-mismatch-shows-the-address-as-reported-and-as-written-never-the-escaped-form
  ;; Tower's guard (sl-u4nl): the escaping is for comparing only
  (testing "region, path"
    (let [m (um/region-match "/feed|x" "http://h/a|b[c]?q=a|b")]
      (is (= [:path "/feed|x" "/a|b[c]"] ((juxt :reason :expected :actual) m)))
      (is (re-find #"browser is on '/a\|b\[c\]'" (:message m)))
      (is (not (re-find #"%7C|%5B" (:message m))))))
  (testing "region, fragment"
    (let [m (um/region-match "/f#a|b" "http://h/f#x{y}")]
      (is (= [:fragment "a|b" "x{y}"] ((juxt :reason :expected :actual) m)))))
  (testing "exactly, path, fragment and query"
    (is (= [:path "/a|b" "/a[c]"]
           ((juxt :reason :expected :actual) (um/exact-match "http://h/a|b" "http://h/a[c]"))))
    (is (= [:fragment "x|y" "x{y}"]
           ((juxt :reason :expected :actual) (um/exact-match "http://h/p#x|y" "http://h/p#x{y}"))))
    (let [m (um/exact-match "http://h/p?q=a|b" "http://h/p?q=a{b}&z=%zz")]
      (is (= [:query {"q" ["a|b"]} {"q" ["a{b}"] "z" ["%zz"]}] ((juxt :reason :expected :actual) m)))
      (is (re-find #"browser has 'q=a\{b\}&z=%zz'" (:message m)))))
  (testing "about:blank is named as given"
    (is (= "about:blank" (:actual (um/region-match "/" "about:blank"))))))
