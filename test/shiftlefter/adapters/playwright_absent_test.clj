(ns shiftlefter.adapters.playwright-absent-test
  "sl-4s4f (Warden A37): two `^com.microsoft.playwright.Locator` hints made
   the Playwright namespace name a Playwright class at COMPILE time, so with
   `:adapter :playwright` and no Playwright jar the adapter gave 'Syntax
   error compiling . at (…)' in place of :adapter/dependency-missing.

   The honest proof is a JVM without the jar: one child JVM on this test
   run's own classpath with every Playwright jar filtered out. In it the
   namespace compiles, the planning check names the missing dependency,
   and USING the adapter (the planning-fallback path, the REPL) gives the
   clear :adapter/dependency-missing error. No browser is launched."
  (:require [clojure.edn :as edn]
            [clojure.java.shell :as shell]
            [clojure.string :as str]
            [clojure.test :refer [deftest is]]))

(def ^:private child-script
  "(let [loaded (try (require 'shiftlefter.webdriver.playwright.browser) :ok
                     (catch Throwable t (str (.getName (class t)) \": \" (ex-message t))))
         _ (require 'shiftlefter.adapters.playwright 'shiftlefter.adapters.registry)
         class-absent? (nil? (try (Class/forName \"com.microsoft.playwright.Locator\")
                                  (catch ClassNotFoundException _ nil)))
         created ((resolve 'shiftlefter.adapters.playwright/create-browser) {:headless true})
         planning ((resolve 'shiftlefter.adapters.registry/adapter-availability-errors)
                   {:web {:type :web :adapter :playwright}})]
     (prn {:class-absent? class-absent?
           :browser-ns loaded
           :created-error (select-keys (:error created) [:type :message])
           :planning (mapv :type planning)})
     (shutdown-agents))")

(defn- without-playwright
  "This JVM's classpath with every Playwright jar removed."
  []
  (->> (str/split (System/getProperty "java.class.path") (re-pattern java.io.File/pathSeparator))
       (remove #(str/includes? % "com/microsoft/playwright"))
       (str/join java.io.File/pathSeparator)))

(deftest without-the-playwright-jar-the-namespace-loads-and-using-it-names-the-dependency
  (let [java (str (System/getProperty "java.home") "/bin/java")
        {:keys [exit out err]} (shell/sh java "-cp" (without-playwright) "clojure.main" "-e" child-script)
        r (when (zero? exit) (edn/read-string (last (str/split-lines out))))]
    (is (zero? exit) (str out "\n" err))
    (is (:class-absent? r) "the child JVM really has no Playwright")
    (is (= :ok (:browser-ns r)) "the Playwright namespace compiles without the jar")
    (is (= :adapter/dependency-missing (get-in r [:created-error :type])) (pr-str r))
    (is (str/includes? (str (get-in r [:created-error :message])) "com.microsoft.playwright/playwright")
        "the message names the dependency to add")
    (is (= [:config/adapter-not-bundled] (:planning r)) "the planning check still catches it first")))
