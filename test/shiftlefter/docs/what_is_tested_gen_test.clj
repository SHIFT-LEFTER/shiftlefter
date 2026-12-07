(ns shiftlefter.docs.what-is-tested-gen-test
  "Drift guard for docs/WHAT-IS-TESTED.md (sl-gq69): the committed page's
   generated regions equal a fresh rendering, every region the page names has
   a renderer and every renderer has a region, and the numbers in the page
   are the ones the asserting tests see."
  (:require [clojure.set :as set]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.demo.fixture.playground :as pg]
            [shiftlefter.docs.what-is-tested-gen :as gen]
            [shiftlefter.gherkin.compliance :as compliance]))

(defn- page [] (slurp gen/page-path))

(deftest committed-page-is-current
  (testing "refilling the committed page changes nothing (regenerate with bin/gen-what-is-tested)"
    (let [md (page)]
      (is (= md (gen/fill md))
          "docs/WHAT-IS-TESTED.md is stale — run bin/gen-what-is-tested"))))

(deftest regions-and-renderers-agree
  (let [named (set (gen/region-names (page)))
        known (set (keys (gen/regions)))]
    (testing "every marked region has a renderer"
      (is (empty? (set/difference named known))))
    (testing "every renderer has a marked region (no orphan generator)"
      (is (empty? (set/difference known named))))
    (testing "every opener has its closer"
      (doseq [nm named]
        (is (str/includes? (page) (str "<!-- /gen:" nm " -->")) nm)))))

(deftest numbers-come-from-the-asserted-vars
  (let [md (page)
        by (frequencies (map :support pg/cases))]
    (testing "the support counts on the page are the playground's own"
      (doseq [[k n] by]
        (is (str/includes? md (str "| `" (name k) "` | ")) (name k))
        (is (re-find (re-pattern (str "\\| `" (name k) "` \\| [^|]+ \\| " n " \\|")) md)
            (str (name k) " count " n))))
    (testing "the corpus pin on the page is the compliance namespace's"
      (is (str/includes? md compliance/corpus-snapshot)))))

(deftest fill-is-deterministic-and-loud
  (testing "two renderings are byte-identical"
    (is (= (gen/regions) (gen/regions))))
  (testing "an unknown region name throws instead of leaving stale text"
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #"unknown region"
                          (gen/fill "<!-- gen:nope -->\nx\n<!-- /gen:nope -->" {})))))
