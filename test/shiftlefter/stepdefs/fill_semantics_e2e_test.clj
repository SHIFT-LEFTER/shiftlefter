(ns shiftlefter.stepdefs.fill-semantics-e2e-test
  "The live pair for sl-cjpk: on a PREFILLED field, `fill!` leaves exactly
   the new text and `type!` leaves old + new, identically on both backends,
   for a plain input, a textarea, a controlled input that restores its value
   on a bare clear, and a contenteditable. Gated like every live test."
  (:require [clojure.test :refer [deftest is testing]]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.demo.fixture.forms]
            [shiftlefter.examples.e2e-helpers :as h]))

(defn- t [id] {:q {:css (str "#" id)}})

(defn- check-fill-semantics [browser]
  (testing "fills REPLACES on a prefilled input"
    (bp/fill! browser (t "plain") "new value")
    (is (= "new value" (bp/get-value browser (t "plain")))))
  (testing "types APPENDS on a prefilled input"
    (bp/type! browser (t "notes") " and more")
    (is (= "old notes and more" (bp/get-value browser (t "notes")))))
  (testing "fills replaces a textarea too"
    (bp/fill! browser (t "notes") "fresh notes")
    (is (= "fresh notes" (bp/get-value browser (t "notes")))))
  (testing "a controlled input that restores its value on a bare clear ends up holding exactly the new text"
    (bp/fill! browser (t "sticky") "unstuck")
    (is (= "unstuck" (bp/get-value browser (t "sticky")))))
  (testing "types onto the controlled input appends"
    (bp/type! browser (t "sticky") "!")
    (is (= "unstuck!" (bp/get-value browser (t "sticky")))))
  (testing "fills replaces a contenteditable's text"
    (bp/fill! browser (t "editable") "edited")
    (is (= "edited" (bp/get-text browser (t "editable"))))))

(deftest ^:e2e fill-and-type-semantics-etaoin
  (if-not h/live?
    (is true "skipped — SHIFTLEFTER_LIVE_WEBDRIVER not set")
    (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [:forms] :path "/forms"}
                    (fn [{:keys [browser]}] (check-fill-semantics browser)))))

(deftest ^:e2e fill-and-type-semantics-playwright
  (if-not h/live-playwright?
    (is true "skipped — SHIFTLEFTER_LIVE_PLAYWRIGHT not set")
    (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [:forms] :path "/forms" :adapter :playwright}
                    (fn [{:keys [browser]}] (check-fill-semantics browser)))))
