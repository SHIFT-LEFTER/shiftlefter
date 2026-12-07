(ns shiftlefter.demo.fixture.playground-test
  "Default-suite tests for the locator playground (sl-73wa): the pages serve,
   the matrix is well-formed and closed, the HTML rows and matrix.edn agree
   (same data, proven), every case's element is in the markup, the ?change=
   dial renders the declared changes, and the nesting glossary loads and
   addresses the DOM statically. No browser; the live half is
   playground_e2e_test."
  (:require [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.demo.fixture.playground :as pg]
            [shiftlefter.demo.fixture.playground.common :as c]
            [shiftlefter.demo.fixture.server :as server]
            [shiftlefter.intent.loader :as loader]
            [shiftlefter.intent.resolve :as resolve]))

(def ^:private intents-dir "test/fixtures/playground/intents")

(defn- http-get
  "GET url → {:status :body}. No keep-alive (sl-7hb1)."
  [url]
  (let [conn (doto (.openConnection (java.net.URL. url))
               (.setInstanceFollowRedirects false)
               (.setRequestProperty "Connection" "close"))
        status (.getResponseCode conn)]
    {:status status
     :body (try (slurp (if (< status 400) (.getInputStream conn) (.getErrorStream conn)))
                (catch Exception _ nil))}))

(defn- with-playground
  "Run f with the base url of a fixture server serving only the playground."
  [f]
  (server/with-fixture-server {:pages [:playground]}
    (fn [{:keys [base-url]}] (f base-url))))

(def ^:private row-re
  #"<tr data-sl-case=\"([^\"]*)\" data-sl-element=\"([^\"]*)\" data-sl-strategy=\"([^\"]*)\" data-sl-support=\"([^\"]*)\" data-sl-ref=\"([^\"]*)\">")

(defn- rows [html]
  (set (for [[_ case element strategy support ref] (re-seq row-re html)]
         [case element (keyword strategy) (keyword support) (if (= ref "none") nil ref)])))

(defn- expected-rows [cases]
  (set (for [{:keys [case element strategy support ref]} cases] [case element strategy support ref])))

;; -----------------------------------------------------------------------------

(deftest cases-are-well-formed-and-closed
  (testing "every case passes the schema check and the vocabulary is closed"
    (is (= [] (keep (fn [k] (when-let [p (c/case-problems k)] [(:case k) p])) pg/cases))))
  (testing "slugs are unique site-wide"
    (is (= (count pg/cases) (count (set (map :case pg/cases))))))
  (testing "all four support values occur, and incidental occurs exactly once (the three-level case)"
    (let [by (frequencies (map :support pg/cases))]
      (is (= c/support-values (set (keys by))))
      (is (= 1 (:incidental by)))
      (is (= "nesting.devices.deepest.name" (:case (first (filter #(= :incidental (:support %)) pg/cases)))))))
  (testing "planned cases name a bead"
    (is (every? #(str/starts-with? (:ref %) "sl-") (filter #(= :planned (:support %)) pg/cases)))))

(deftest pages-serve-and-rows-match-the-matrix
  (with-playground (fn [base]
    (testing "index and matrix"
      (is (= 200 (:status (http-get (str base "/playground")))))
      (let [{:keys [status body]} (http-get (str base "/playground/matrix.edn"))
            m (edn/read-string body)]
        (is (= 200 status))
        (is (= (count pg/cases) (count (:cases m))))
        (is (= c/support-values (set (keys (get-in m [:vocabulary :support])))))))
    (doseq [[page path] c/pages]
      (testing (str "page " page " serves and its rows equal the matrix's cases for it")
        (let [{:keys [status body]} (http-get (str base path))]
          (is (= 200 status))
          (is (= (expected-rows (filter #(= page (:page %)) pg/cases)) (rows body))))))
    (testing "the served matrix.edn equals the in-memory matrix (one source)"
      (is (= pg/matrix (edn/read-string (:body (http-get (str base "/playground/matrix.edn"))))))))))

(deftest every-case-element-is-in-the-markup
  (with-playground (fn [base]
    (let [html-of (fn [path] (:body (http-get (str base path))))
          wild (str (html-of "/playground/wild") (html-of "/playground/wild/frame") (html-of "/playground/wild/twin"))
          page-html {:locators (html-of "/playground/locators")
                     :elements (html-of "/playground/elements")
                     :nesting (html-of "/playground/nesting")
                     :wild wild}]
      (doseq [{:keys [case page element]} pg/cases]
        (is (str/includes? (page-html page) (str "data-sl-element=\"" element "\""))
            (str case " must tag its element " element " on the " (name page) " page")))))))

(deftest the-change-dial-renders-the-declared-changes
  (with-playground (fn [base]
    (let [get-change (fn [ch] (http-get (str base "/playground/locators?change=" ch)))
          ;; the controls only — the matrix table at the foot of every page
          ;; quotes bindings and notes, so "Place order" appears there always
          body (fn [ch] (re-find #"(?s)<section class=\"sl-controls\".*?</section>" (:body (get-change ch))))]
      (testing "none and an absent query string are the same page"
        (is (= (:body (http-get (str base "/playground/locators"))) (:body (get-change "none")))))
      (testing "copy edits the visible copy"
        (is (str/includes? (body "copy") ">Submit order<"))
        (is (not (str/includes? (body "copy") "Place order"))))
      (testing "i18n switches the locale and the strings"
        (is (str/includes? (:body (get-change "i18n")) "lang=\"de\""))
        (is (str/includes? (body "i18n") "Bestellung aufgeben")))
      (testing "reskin hashes every class but keeps ids and the test attribute"
        (let [b (body "reskin")]
          (is (not (str/includes? b "btn-primary")))
          (is (str/includes? b "id=\"submit-order\""))
          (is (str/includes? b "data-testid=\"checkout.submitOrder\""))))
      (testing "rename regenerates ids and classes, carries the test attribute"
        (let [b (body "rename")]
          (is (not (str/includes? b "id=\"submit-order\"")))
          (is (not (str/includes? b "btn-primary")))
          (is (str/includes? b "data-testid=\"checkout.submitOrder\""))))
      (testing "restructure puts the button before the input and the label after it"
        (let [b (body "restructure")]
          (is (< (str/index-of b "data-testid=\"checkout.submitOrder\"") (str/index-of b "data-testid=\"checkout.email\"")))
          (is (< (str/index-of b "data-testid=\"checkout.email\"") (str/index-of b "<label")))))
      (testing "an unknown change is a loud 400"
        (is (= 400 (:status (get-change "bogus")))))))))

(deftest the-unpredictable-collection-cycles
  (with-playground (fn [base]
    (let [count-notes (fn [] (count (re-seq #"class=\"note\"" (:body (http-get (str base "/playground/nesting"))))))]
      (is (= [2 3 5 2] [(count-notes) (count-notes) (count-notes) (count-notes)]))))))

(deftest the-nesting-glossary-loads-and-addresses-the-page
  (let [{:keys [ok errors]} (loader/load-all-intents intents-dir)]
    (testing "the glossary loads clean"
      (is (nil? errors)))
    (testing "every address case parses and validates statically against it"
      (doseq [{:keys [case address]} (filter :address pg/cases)]
        (let [parsed (resolve/parse-intent-ref address)]
          (is (nil? (:error parsed)) (str case ": " address " must parse"))
          (when-not (:error parsed)
            (is (nil? (resolve/validate-path-static ok (:ok parsed) :web))
                (str case ": " address " must validate against the glossary"))))))))
