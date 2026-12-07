(ns shiftlefter.webdriver.playwright.role-options-test
  "sl-y8u0 (Warden 0.5.8), without a browser: the role read's options are
   built for the scope's OWN getByRole. Page and Frame each declare
   getByRole(AriaRole, <their own GetByRoleOptions>); a Page's options
   handed to a Frame cannot dispatch, so every role read inside a frame
   errored and read :unverified. The live frame case in
   stepdefs/identity_error_e2e_test is the behavior proof."
  (:require [clojure.test :refer [deftest is testing]]
            [shiftlefter.webdriver.playwright.browser :as pwb])
  (:import [com.microsoft.playwright Frame Page]
           [com.microsoft.playwright.options AriaRole]))

(defn- getByRole-options-param
  "The options parameter type of `iface`'s two-argument getByRole."
  [^Class iface]
  (->> (.getMethods iface)
       (filter #(and (= "getByRole" (.getName ^java.lang.reflect.Method %))
                     (= 2 (.getParameterCount ^java.lang.reflect.Method %))
                     (= AriaRole (first (.getParameterTypes ^java.lang.reflect.Method %)))))
       (map #(second (.getParameterTypes ^java.lang.reflect.Method %)))
       first))

(deftest the-options-class-is-the-one-the-scopes-getByRole-takes
  (testing "a Frame"
    (let [frame (reify Frame)]
      (is (= (getByRole-options-param Frame) (pwb/role-options-class frame)))
      (is (not= (getByRole-options-param Page) (pwb/role-options-class frame))
          "the two classes really differ: the bug's precondition")))
  (testing "a Page"
    (is (= (getByRole-options-param Page) (pwb/role-options-class (reify Page))))))
