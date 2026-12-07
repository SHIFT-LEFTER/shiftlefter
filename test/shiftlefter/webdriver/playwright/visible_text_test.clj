(ns shiftlefter.webdriver.playwright.visible-text-test
  "sl-xdkx: Playwright's text read is WebDriver's own visible-text routine,
   Selenium's compiled getVisibleText atom, vendored unedited with its
   licence. Without a browser: the file is a licence header then the
   function, byte for byte what its header's SHA-256 names, and get-text
   evaluates exactly that function on the element. The live pair is
   demo/fixture/hidden_text_e2e_test."
  (:require [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.webdriver.playwright.browser :as pwb])
  (:import [com.microsoft.playwright Locator Locator$EvaluateOptions Page]
           [java.security MessageDigest]))

(def ^:private resource "shiftlefter/atoms/get-visible-text.js")

(defn- sha-256 [^String s]
  (let [d (.digest (MessageDigest/getInstance "SHA-256") (.getBytes s "UTF-8"))]
    (apply str (map #(format "%02x" (bit-and % 0xff)) d))))

(deftest the-vendored-atom-is-a-licence-header-then-the-unedited-function
  (let [src (slurp (io/resource resource))
        header (subs src 0 (str/index-of src "*/\n"))
        f (pwb/visible-text-atom)]
    (testing "the header carries the licence, the source and the hashes"
      (is (str/includes? header "Copyright 2011-2017 Software Freedom Conservancy"))
      (is (str/includes? header "Licensed under the Apache License, Version 2.0"))
      (is (str/includes? header "FIREFOX_161_0_RELEASE/remote/marionette/atom.sys.mjs"))
      (is (str/includes? header "0c89d88431063036e420b5297b98872da7cb528338ee550715b34c90e9701fba")
          "the source file's SHA-256")
      (is (str/includes? header "33c6b7841a59aaaad55744909c0600f066fd5593") "the Selenium commit"))
    (testing "the licence text is beside it"
      (is (str/includes? (slurp (io/resource "shiftlefter/atoms/LICENSE-selenium"))
                         "Apache License\n                           Version 2.0, January 2004")))
    (testing "the function is the header's bytes: never hand-edited"
      (is (str/starts-with? f "function(){"))
      (is (= (sha-256 f) (second (re-find #"SHA-256 of it:\s+\*\s+([0-9a-f]{64})" header))))
      (is (= "805cc31354a0c23aecba2177066152e0348a7f3d51ed9699f1ec46ff619deb53" (sha-256 f))))))

(deftest get-text-evaluates-the-atom-on-the-element
  (let [scripts (atom [])
        loc (reify Locator
              (^Object evaluate [_ ^String s] (swap! scripts conj s) "svgtext")
              (^Object evaluate [_ ^String s ^Object _arg ^Locator$EvaluateOptions _o]
                (swap! scripts conj s) "svgtext"))
        page (reify Page
               (^boolean isClosed [_] false)
               (^Locator locator [_ ^String _sel] loc))
        b (pwb/make-playwright-browser
           page {:playwright nil :browser nil :context nil
                 :last-dialog (atom nil) :active-frame (atom nil)})]
    (testing "a query target"
      (is (= "svgtext" (bp/get-text b {:q {:id "svgtext"}}))))
    (testing "a handle target"
      (is (= "svgtext" (bp/get-text b {:el loc}))))
    (is (= [(pwb/visible-text-atom) (pwb/visible-text-atom)] @scripts)
        "one evaluate each, of the vendored function and nothing else")))
