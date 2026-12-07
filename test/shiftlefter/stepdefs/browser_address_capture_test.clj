(ns shiftlefter.stepdefs.browser-address-capture-test
  "The page-address capture family (sl-rl57): four reading-only frames on
   the capture verb — the whole address, its path, one named query
   parameter, its fragment — behind a fake browser whose address can move
   between polls. No browser anywhere.

   Pinned here: each frame binds its named groups; the poll waits for the
   address to move (a single-page app changes it after the click returns);
   the failure names the address read and the pattern; an address with no
   scheme://authority (about:blank) fails the same way on every frame,
   never as a splitter exception; `?flag` and `?tab=` are present with an
   empty value and only a missing name is absent; a captured address or
   path is consumed by `opens the browser to {x}` and `should be on {x}`;
   the planner's producer check is satisfied by a name this step produces;
   the glossary's schema prose carries the same noun phrases as the code."
  (:require [babashka.fs :as fs]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing use-fixtures]]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.capabilities.ctx :as cap]
            [shiftlefter.intent.state :as intent-state]
            [shiftlefter.stepdefs.browser :as browser]
            [shiftlefter.stepengine.bind :as bind]
            [shiftlefter.stepengine.bindings :as bindings]
            [shiftlefter.stepengine.registry :as registry]
            [shiftlefter.svo.bindings-lint :as bindings-lint]
            [shiftlefter.svo.glossary :as glossary]))

(use-fixtures :each
  (fn [f]
    (registry/clear-registry!)
    (intent-state/clear-intents!)
    (require 'shiftlefter.stepdefs.browser :reload)
    (f)))

;; -----------------------------------------------------------------------------
;; A browser that is only an address
;; -----------------------------------------------------------------------------

(defn- address-browser
  "A browser whose `get-url` answers `addresses` in order, repeating the
   last one; `open-to!` records the URL it was given. Returns
   [browser calls-atom]."
  [& addresses]
  (let [remaining (atom addresses)
        calls (atom [])]
    [(reify
       #_{:clj-kondo/ignore [:missing-protocol-method]}
       bp/IBrowser
       (get-url [_]
         (swap! calls conj :get-url)
         (let [[a & more] @remaining]
           (when (seq more) (swap! remaining rest))
           a))
       (open-to! [this url]
         (swap! calls conj [:open-to url])
         this))
     calls]))

(defn- ctx-for [browser base-url]
  (-> (cap/assoc-capability {} :web browser :ephemeral :alice)
      (cap/assoc-run-interfaces
       {:web {:type :web :adapter :etaoin :config {:base-url base-url}}})))

(defn- find-stepdef [text]
  (first (filter #(re-matches (:pattern %) text) (registry/all-stepdefs))))

(defn- invoke-step
  "Invoke the stepdef `text` binds, with the engine's capture normalization
   (browser_test's helper, repeated: value slots lose their quotes and
   {binding} tokens resolve before the fn body runs)."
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

(defn- failure
  "Run `text` with a short poll and return the ex-data of its failure."
  [text ctx]
  (binding [browser/*retry-timeout-ms* 120]
    (try (invoke-step text ctx)
         ::no-failure
         (catch clojure.lang.ExceptionInfo e
           (let [d (ex-data e)]
             ;; Exhaustion is the kernel's poll-timeout record; the step's
             ;; own failure rides it as :last-error {:message :type :data}.
             (if-let [le (:last-error d)]
               (merge (:data le) (select-keys le [:type :message]))
               d))))))

(def ^:private article
  "http://localhost:3000/article/bob's-first-post?tab=comments&lang=en%20gb&flag&empty=#top")

;; -----------------------------------------------------------------------------
;; Each frame binds
;; -----------------------------------------------------------------------------

(deftest every-frame-binds-its-named-groups
  (let [[b _] (address-browser article)
        ctx (ctx-for b "http://localhost:3000")]
    (testing "the whole address, as the browser reports it, find semantics"
      (let [ctx' (invoke-step ":alice captures the page address matching /(?<articleAddress>\\/article\\/[^?#]+)/" ctx)]
        (is (= "/article/bob's-first-post" (bound ctx' :articleAddress))))
      (let [ctx' (invoke-step ":alice captures the page address matching /(?<whole>.*)/" ctx)]
        (is (= article (bound ctx' :whole)))))
    (testing "the raw path"
      (let [ctx' (invoke-step ":alice captures the page address path matching /(?<path>.*)/" ctx)]
        (is (= "/article/bob's-first-post" (bound ctx' :path)))))
    (testing "one named parameter, RAW as in the address (sl-1f1f); the first occurrence"
      (let [ctx' (invoke-step ":alice captures the page address parameter 'lang' matching /(?<lang>.*)/" ctx)]
        (is (= "en%20gb" (bound ctx' :lang))))
      (let [ctx' (invoke-step ":alice captures the page address parameter 'tab' matching /(?<tab>[a-z]+)/" ctx)]
        (is (= "comments" (bound ctx' :tab)))))
    (testing "the parameter's name may itself be a binding"
      (let [ctx' (-> ctx
                     (bindings/merge-bindings {:which "tab"})
                     (as-> c (invoke-step ":alice captures the page address parameter {which} matching /(?<tab>.*)/" c)))]
        (is (= "comments" (bound ctx' :tab)))))
    (testing "the raw fragment"
      (let [ctx' (invoke-step ":alice captures the page address fragment matching /(?<anchor>.*)/" ctx)]
        (is (= "top" (bound ctx' :anchor)))))))

(deftest a-parameter-with-no-value-is-present-and-empty
  (let [[b _] (address-browser article)
        ctx (ctx-for b nil)]
    (testing "?flag — present, empty (Tower condition 3)"
      (is (= "" (bound (invoke-step ":alice captures the page address parameter 'flag' matching /(?<f>.*)/" ctx) :f))))
    (testing "?empty= — present, empty"
      (is (= "" (bound (invoke-step ":alice captures the page address parameter 'empty' matching /(?<e>.*)/" ctx) :e))))
    (testing "a missing name is absent, and says so with the address"
      (let [d (failure ":alice captures the page address parameter 'missing' matching /(?<m>.*)/" ctx)]
        (is (= :bindings/capture-failure (:type d)))
        (is (= (str "The page address has no parameter 'missing' — the address was " article)
               (:message d)))))))

;; -----------------------------------------------------------------------------
;; The poll: the address moves after the click returned
;; -----------------------------------------------------------------------------

(deftest the-capture-waits-for-the-address-to-move
  (let [[b calls] (address-browser "http://h/editor" "http://h/editor" "http://h/editor"
                                   "http://h/article/x")
        ctx (ctx-for b nil)
        ctx' (invoke-step ":alice captures the page address matching /\\/article\\/(?<slug>.+)/" ctx)]
    (is (= "x" (bound ctx' :slug)))
    (is (<= 4 (count (filter #{:get-url} @calls))) "the address was re-read every poll")))

;; -----------------------------------------------------------------------------
;; Failures name the address read and the pattern
;; -----------------------------------------------------------------------------

(deftest failures-name-the-address-and-the-pattern
  (let [[b _] (address-browser "http://localhost:3000/editor")
        ctx (ctx-for b nil)]
    (testing "the whole address"
      (let [d (failure ":alice captures the page address matching /(?<a>\\/article\\/.+)/" ctx)]
        (is (= :bindings/capture-failure (:type d)))
        (is (= "The page address did not match /(?<a>\\/article\\/.+)/ — the address was http://localhost:3000/editor"
               (:message d)))
        (is (= "http://localhost:3000/editor" (:address d)))
        (is (= :address (:part d)))))
    (testing "the path"
      (let [d (failure ":alice captures the page address path matching /(?<a>\\/article\\/.+)/" ctx)]
        (is (= "The page address path did not match /(?<a>\\/article\\/.+)/ — it was '/editor' (address http://localhost:3000/editor)"
               (:message d)))
        (is (= "/editor" (:text d)))))
    (testing "a parameter that is there but does not match"
      (let [[b2 _] (address-browser "http://h/p?tab=comments")
            d (failure ":alice captures the page address parameter 'tab' matching /(?<t>\\d+)/" (ctx-for b2 nil))]
        (is (= "The page address parameter 'tab' did not match /(?<t>\\d+)/ — it was 'comments' (address http://h/p?tab=comments)"
               (:message d)))))
    (testing "no fragment"
      (let [d (failure ":alice captures the page address fragment matching /(?<f>.*)/" ctx)]
        (is (= "The page address has no fragment — the address was http://localhost:3000/editor"
               (:message d)))))))

(deftest about-blank-fails-as-a-capture-failure-on-every-frame
  ;; Tower condition 2: no scheme://authority → the ordinary failure naming
  ;; the address, never an exception out of the splitter.
  (let [[b _] (address-browser "about:blank")
        ctx (ctx-for b nil)]
    (doseq [[text message]
            [[":alice captures the page address matching /(?<a>\\/article\\/.+)/"
              "The page address did not match /(?<a>\\/article\\/.+)/ — the address was about:blank"]
             [":alice captures the page address path matching /(?<p>.*)/"
              "The page address has no path to read — the address was about:blank"]
             [":alice captures the page address parameter 'tab' matching /(?<t>.*)/"
              "The page address has no parameter 'tab' — the address was about:blank"]
             [":alice captures the page address fragment matching /(?<f>.*)/"
              "The page address has no fragment — the address was about:blank"]]]
      (let [d (failure text ctx)]
        (is (= :bindings/capture-failure (:type d)) text)
        (is (= message (:message d)) text)))))

(deftest split-address-edge-cases
  (let [split #'browser/split-address]
    (is (= {:path "/a/b" :query nil :fragment nil} (split "http://h/a/b")))
    (is (= {:path "/" :query nil :fragment nil} (split "http://h")))
    (is (= {:path "/" :query "x=1" :fragment nil} (split "https://h:8443?x=1")))
    (is (= {:path "/a" :query "q=1&r" :fragment "f?not-a-query"}
           (split "http://user@h:1/a?q=1&r#f?not-a-query"))
        "the first # ends the query; a ? inside the fragment is fragment")
    (is (= {:path "/a" :query nil :fragment ""} (split "http://h/a#")))
    (is (= {:path "/a" :query "" :fragment nil} (split "http://h/a?")))
    (is (= {:path "/tmp/x.html" :query nil :fragment nil} (split "file:///tmp/x.html")))
    (is (nil? (split "about:blank")))
    (is (nil? (split "data:text/html,hi")))
    (is (nil? (split "")))))

;; -----------------------------------------------------------------------------
;; A captured address or path is handed on
;; -----------------------------------------------------------------------------

(deftest a-captured-address-or-path-goes-into-the-location-slots
  (let [[b calls] (address-browser article)
        ctx (-> (ctx-for b "http://localhost:3000")
                (as-> c (invoke-step ":alice captures the page address matching /(?<whole>.*)/" c))
                (as-> c (invoke-step ":alice captures the page address path matching /(?<path>.*)/" c)))]
    (testing "opens the browser to {whole}: a scheme-ful value passes untouched"
      (invoke-step ":alice opens the browser to {whole}" ctx)
      (is (= [:open-to article] (last @calls))))
    (testing "opens the browser to {path}: resolved against :base-url, apostrophe intact"
      (invoke-step ":alice opens the browser to {path}" ctx)
      (is (= [:open-to "http://localhost:3000/article/bob's-first-post"] (last @calls))))
    (testing "should be on {whole}: the region match (path + fragment) passes"
      (is (map? (invoke-step ":alice should be on {whole}" ctx))))
    (testing "should be on {path}: passes once the browser is at the path (as after
              opens the browser to {path}); the region match reads path + fragment,
              so a bare path never matches an address that still carries one"
      (let [[b2 _] (address-browser "http://localhost:3000/article/bob's-first-post")
            ctx2 (assoc (ctx-for b2 "http://localhost:3000") :sl/bindings (:sl/bindings ctx))]
        (is (map? (invoke-step ":alice should be on {path}" ctx2))))
      (binding [browser/*retry-timeout-ms* 120]
        (is (thrown? clojure.lang.ExceptionInfo (invoke-step ":alice should be on {path}" ctx)))))))

;; -----------------------------------------------------------------------------
;; The planner: a name this step produces satisfies the producer check
;; -----------------------------------------------------------------------------

(defn- bound-step [text]
  (let [stepdef (find-stepdef text)
        captures (vec (rest (re-matches (:pattern stepdef) text)))]
    {:status :matched
     :step {:step/text text :step/id text :step/location {:line 1 :column 1}}
     :binding {:captures captures
               :slot-kinds (bind/default-slot-kinds (:metadata stepdef) (count captures))
               :metadata (:metadata stepdef)}}))

(defn- lint [& texts]
  (bindings-lint/check-plans
   [{:plan/pickle {:pickle/source-file "f.feature"}
     :plan/hooks []
     :plan/runnable? true
     :plan/steps (mapv bound-step texts)}]
   nil))

(deftest the-planner-sees-this-step-as-a-producer
  (testing "capture, then navigate and assert on the name: clean"
    (is (empty? (lint ":alice captures the page address matching /(?<articleAddress>\\/article\\/.+)/"
                      ":bob opens the browser to {articleAddress}"
                      ":bob should be on {articleAddress}"))))
  (testing "every frame produces"
    (is (empty? (lint ":alice captures the page address path matching /(?<p>.*)/"
                      ":alice captures the page address parameter 'tab' matching /(?<t>.*)/"
                      ":alice captures the page address fragment matching /(?<f>.*)/"
                      ":bob opens the browser to {p}"
                      ":bob should be on exactly {t}"
                      ":bob fills {:id \"x\"} with {f}"))))
  (testing "consumption is forward-only"
    (is (= [:bindings/consumed-without-producer]
           (map :type (lint ":bob opens the browser to {articleAddress}"
                            ":alice captures the page address matching /(?<articleAddress>.*)/")))))
  (testing "all-unnamed is the capture verb's error, pointing at should see … matching"
    (is (= [:bindings/unnamed-only-groups]
           (map :type (lint ":alice captures the page address matching /\\/article\\/(.+)/")))))
  (testing "sl-b6dg: an Intent.element shape ref binds every page-address frame"
    (doseq [text [":alice captures the page address matching Article.address"
                  ":alice captures the page address path matching Article.address"
                  ":alice captures the page address parameter 'tab' matching Article.address"
                  ":alice captures the decoded page address parameter 'tab' matching Article.address"
                  ":alice captures the page address fragment matching Article.address"]]
      (is (some? (find-stepdef text)) text))))

;; -----------------------------------------------------------------------------
;; One home for the noun phrases
;; -----------------------------------------------------------------------------

(deftest the-glossary-prose-carries-the-same-nouns-as-the-code
  (let [frames (get-in (glossary/load-default-glossaries) [:verbs :web :capture :frames])]
    (doseq [[frame noun] [[:address @#'browser/address-noun]
                          [:path @#'browser/address-path-noun]
                          [:parameter @#'browser/address-parameter-noun]
                          [:decoded-parameter @#'browser/address-decoded-parameter-noun]
                          [:fragment @#'browser/address-fragment-noun]]]
      (is (str/includes? (get-in frames [frame :pattern]) noun)
          (str "glossary frame " frame " must carry the code's noun: " noun))
      (is (keyword? (get-in frames [frame :implicit-object])) (str frame " has an implicit object"))
      (is (= :matcher (get-in frames [frame :arg-kinds :match])))))
  (testing "sl-b6dg: no page-address frame keeps a private inline-only slot"
    (is (nil? (resolve 'shiftlefter.stepdefs.browser/inline-matcher-re)))))

;; -----------------------------------------------------------------------------
;; sl-1f1f (Chair, 2026-11-20): RAW by default, a WHATWG-decoded frame
;; -----------------------------------------------------------------------------

(def ^:private tricky
  "http://h/p?plus=ab+cd&real=ab%2Bcd&amp=a%26b&bad=%E9&pct=50%&cafe=caf%C3%A9&split=%C3")

(deftest the-raw-frame-replays-and-the-decoded-frame-reads-as-text
  (let [[b] (address-browser tricky)
        ctx (ctx-for b nil)
        raw (fn [k] (bound (invoke-step (str ":alice captures the page address parameter '" k "' matching /(?<v>.*)/") ctx) :v))
        dec (fn [k] (bound (invoke-step (str ":alice captures the decoded page address parameter '" k "' matching /(?<v>.*)/") ctx) :v))]
    (testing "raw: exactly as in the address, so a replay sends what the page had"
      (is (= ["ab+cd" "ab%2Bcd" "a%26b" "%E9" "50%" "caf%C3%A9"]
             (mapv raw ["plus" "real" "amp" "bad" "pct" "cafe"]))))
    (testing "decoded by the WHATWG rule: + a space, %XX as UTF-8, a bad sequence U+FFFD, a lone % kept"
      (is (= ["ab cd" "ab+cd" "a&b" "\uFFFD" "50%" "café" "\uFFFD"]
             (mapv dec ["plus" "real" "amp" "bad" "pct" "cafe" "split"]))))))

(deftest www-form-decode-is-the-whatwg-rule
  (doseq [[in out] [["a+b" "a b"] ["%41" "A"] ["%4" "%4"] ["%zz" "%zz"] ["%" "%"]
                    ["%E2%82%AC" "€"] ["%E2%82" "\uFFFD"] ["%FF%FE" "\uFFFD\uFFFD"] ["" ""]]]
    (is (= out (browser/www-form-decode in)) (pr-str in))))

(deftest a-property-class-in-a-page-address-pattern-is-regex-not-a-binding
  ;; sl-azgh (c), Warden I12: the page-address frames inherited the token
  ;; reading, so a slug pattern with \p{L} was "Unresolved binding token {L}".
  (let [[b] (address-browser "http://h/articles/caf%C3%A9-12?lang=d%C3%A9")
        ctx (ctx-for b nil)]
    (is (= "dé"
           (bound (invoke-step ":alice captures the decoded page address parameter 'lang' matching /(?<lang>\\p{L}+)/" ctx)
                  :lang)))
    (is (= "/articles/caf%C3%A9-12"
           (bound (invoke-step ":alice captures the page address path matching /(?<p>\\/\\p{Alpha}+\\/.*)/" ctx)
                  :p)))))

(deftest www-form-decode-is-the-encoding-standards-utf-8-decoder
  ;; sl-azgh (a), Warden I10: the JDK decoder read %ED%A0%80 (a surrogate,
  ;; CESU-style) as ONE malformed run; the Encoding Standard's decoder
  ;; gives one U+FFFD per byte the next-byte range refuses — three. The
  ;; Warden's other rows, which already agreed, stay pinned beside it.
  (let [r "�"]
    (doseq [[in out] [["%ED%A0%80" (str r r r)]
                      ["%ED%9F%BF" "퟿"]                ; ED's top of range is 9F
                      ["%E2%82" r]                          ; truncated at the end: one
                      ["%C0%AF" (str r r)]                  ; C0 never starts a sequence
                      ["%FF%41" (str r "A")]
                      ["%F0%9F%98%41" (str r "A")]          ; a bad 4th byte is re-read
                      ["%F0%9F%98%80" "😀"]       ; a 4-byte emoji
                      ["%F0%8F%BF%BF" (str r r r r)]        ; F0 needs 90-BF next: overlong
                      ["%F4%90%80%80" (str r r r r)]        ; F4 needs 80-8F next: past U+10FFFF
                      ["%E0%9F%BF" (str r r r)]             ; E0 needs A0-BF next: overlong
                      ["%EF%BB%BFx" "﻿x"]              ; the BOM is kept
                      ["%zz" "%zz"] ["%" "%"] ["%4" "%4"]
                      ["a+b" "a b"] ["%2B" "+"]]]
      (is (= out (browser/www-form-decode in)) (pr-str in)))))

(deftest an-address-part-captures-through-an-elements-shape
  ;; sl-b6dg (Chair, 2026-11-20): `matching Url.token` where Url.token
  ;; has a :shape and an empty :web binding — the SMS step's form.
  (let [dir (fs/create-temp-dir {:prefix "address-shape-"})]
    (try
      (spit (str (fs/file dir "url.edn"))
            (pr-str {:intent "Url"
                     :elements {:token {:bindings {:web {}} :shape "^(\\w+)$"}}}))
      (intent-state/reload-intents! (str dir))
      (let [[b] (address-browser "http://h/order?t=abc123")
            ctx (ctx-for b nil)
            text ":alice captures the page address parameter 't' matching Url.token"
            stepdef (find-stepdef text)
            matcher (doto (re-matcher (:pattern stepdef) text) (.matches))
            raw (mapv #(.group matcher %) (range 1 (inc (.groupCount matcher))))
            kinds (bind/default-slot-kinds (:metadata stepdef) (count raw))
            normalized (bindings/normalize-captures raw kinds ctx
                                                    {:intents (intent-state/get-intents) :interface :web})
            ctx' (apply (:fn stepdef) (into [ctx] (:ok normalized)))]
        (is (nil? (:error normalized)) (pr-str (:error normalized)))
        (is (= "abc123" (bound ctx' :token)) "the one group binds to the element's own name"))
      (finally
        (intent-state/clear-intents!)
        (fs/delete-tree dir)))))

(deftest the-captures-keep-what-the-browser-reported-the-comparison-escaping-never-reaches-them
  ;; sl-u4nl (Tower's guard, 11-22): url-match percent-encodes a few
  ;; characters for java.net.URI, for PARSING AND COMPARING only. The
  ;; captures read the address as reported, raw or WHATWG-decoded.
  (let [[b] (address-browser "http://h/a%7Cb[c]?q=a|b{c}^d&pct=%zz#x|y{z}")
        ctx (ctx-for b nil)
        raw (fn [k] (bound (invoke-step (str ":alice captures the page address parameter '" k "' matching /(?<v>.*)/") ctx) :v))
        dec (fn [k] (bound (invoke-step (str ":alice captures the decoded page address parameter '" k "' matching /(?<v>.*)/") ctx) :v))]
    (is (= ["a|b{c}^d" "%zz"] (mapv raw ["q" "pct"])))
    (is (= ["a|b{c}^d" "%zz"] (mapv dec ["q" "pct"])))
    (is (= "/a%7Cb[c]" (bound (invoke-step ":alice captures the page address path matching /(?<v>.*)/" ctx) :v)))
    (is (= "x|y{z}" (bound (invoke-step ":alice captures the page address fragment matching /(?<v>.*)/" ctx) :v)))))

(deftest a-captured-address-with-a-raw-character-replays
  ;; sl-ryjr (1), the Warden's A43: Alice captures an address her browser
  ;; reported with a raw `|`; Bob's navigation replays it. The whole address
  ;; reaches open-to! byte for byte; a captured PATH resolves against the
  ;; base through the escaped form (one address to a server: %7C is |).
  (let [addr "http://localhost:3000/search?q=a|b{c}^d#x|y"
        [b calls] (address-browser addr)
        ctx (-> (ctx-for b "http://localhost:3000")
                (as-> c (invoke-step ":alice captures the page address matching /(?<whole>.*)/" c)))
        ctx (assoc-in ctx [:sl/bindings :rel] "/search|x/a^b?q=a|b")]
    (invoke-step ":alice opens the browser to {whole}" ctx)
    (is (= [:open-to addr] (last @calls)))
    (invoke-step ":alice opens the browser to {rel}" ctx)
    (is (= [:open-to "http://localhost:3000/search%7Cx/a%5Eb?q=a%7Cb"] (last @calls)))
    (testing "a quoted relative literal takes the same path"
      (invoke-step ":alice opens the browser to '/s?q=a|b'" ctx)
      (is (= [:open-to "http://localhost:3000/s?q=a%7Cb"] (last @calls))))
    (testing "and should be on {whole} reads the page it replayed"
      (is (map? (invoke-step ":alice should be on {whole}" ctx))))))

(defn- fails? [text ctx] (not= ::no-failure (failure text ctx)))

(deftest a-quoted-or-captured-location-is-matched-literally
  ;; sl-ryjr (2), the Chair 11-24: quoted = literal, always (sl-iseq), so a
  ;; `*` or `:name` segment in a quoted or captured location is characters.
  ;; A pattern is declared on an intent's :location :path, reached bare.
  (let [at (fn [addr] (ctx-for (first (address-browser addr)) "http://h"))]
    (testing "should be on '/files/*' is on the region only at /files/*"
      (is (fails? ":alice should be on '/files/*'" (at "http://h/files/x")))
      (is (map? (invoke-step ":alice should be on '/files/*'" (at "http://h/files/*")))))
    (testing "a captured segment starting with a colon matches no other page"
      (let [ctx (-> (at "http://h/users/:me")
                    (as-> c (invoke-step ":alice captures the page address matching /(?<mine>.*)/" c)))
            elsewhere (assoc (at "http://h/users/bob") :sl/bindings (:sl/bindings ctx))]
        (is (map? (invoke-step ":alice should be on {mine}" ctx)))
        (is (fails? ":alice should be on {mine}" elsewhere))))
    (testing "should be on exactly stays literal with a `*` path"
      (is (fails? ":alice should be on exactly 'http://h/files/*'" (at "http://h/files/x")))
      (is (map? (invoke-step ":alice should be on exactly 'http://h/files/*'" (at "http://h/files/*")))))
    (testing "a bare ref keeps the declared pattern"
      (let [dir (fs/create-temp-dir {:prefix "ryjr-docs-"})]
        (try
          (spit (str (fs/file dir "docs.edn"))
                (pr-str {:intent "Docs" :location {:web {:path "/docs/*"}} :elements {}}))
          (intent-state/reload-intents! (str dir))
          (is (map? (invoke-step ":alice should be on Docs" (at "http://h/docs/a/b"))))
          (is (fails? ":alice should be on Docs" (at "http://h/other")))
          (finally
            (intent-state/clear-intents!)
            (fs/delete-tree dir)))))))
