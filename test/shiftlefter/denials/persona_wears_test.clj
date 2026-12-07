(ns shiftlefter.denials.persona-wears-test
  "sl-d7ob (b): a login recipe whose step acts as a PERSONA that wears a
   costume (bind stamps the persona's :wears on the step) would open the
   costume's Chrome, not a fresh browser. It is unprovisionable
   (`:costume-layer`, naming the persona), the same rule as the type's own
   :wears — never silently stripped — and the dry run says so before any
   browser starts, in the record's words. No browser."
  (:require [babashka.fs :as fs]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing use-fixtures]]
            [shiftlefter.denials.expectations :as x]
            [shiftlefter.denials.result-view :as result-view]
            [shiftlefter.denials.session :as session]
            [shiftlefter.stepengine.macros :as macros]
            [shiftlefter.stepengine.registry :as registry]
            [shiftlefter.svo.glossary :as glossary]
            [shiftlefter.test-helpers.fake-app :as app]))

(use-fixtures :once
  (fn [f]
    (registry/clear-registry!)
    (require 'shiftlefter.stepdefs.browser :reload)
    (f)))

(defn- project []
  (let [dir (str (fs/create-temp-dir {:prefix "sl-persona-wears"}))
        subjects (str (fs/path dir "subjects.edn"))
        ini (str (fs/path dir "alicia.ini"))]
    (spit subjects (pr-str {:subjects {:guest {:desc "v" :session {:web {:auth :none}}}
                                       :admin {:desc "Administrator"
                                               :instances [{:id :alicia :wears :alicia-jacket}]
                                               :session {:web {:auth {:macro "alicia logs in"}}}}}}))
    (spit ini "name = alicia logs in\ndescription = d\nsteps =\n  Given :admin/alicia opens the browser to Login\n")
    {:subjects subjects :ini ini}))

(deftest a-recipe-acting-as-a-wearing-persona-is-unprovisionable-and-said-before-the-run
  (let [{:keys [subjects ini]} (project)
        h (app/harness {})
        g (:ok (glossary/load-all-glossaries-strict {:subjects subjects :intents (app/abs-path "glossary/intents")}))
        reg (:registry (macros/load-registries [ini]))
        config (-> (:config h)
                   (assoc-in [:runner :macros :registry-paths] [ini])
                   (assoc-in [:glossaries :subjects] subjects)
                   (assoc :costumes {:alicia-jacket {:interface :web}}))
        r (session/authenticated-as {:type :admin :instance :web
                                     :session {:auth {:macro "alicia logs in"}}
                                     :interfaces (:interfaces h) :registry (:registry h)
                                     :config config :stepdefs (registry/all-stepdefs)
                                     :timing (:timing config) :enforcement (:enforcement config)})]
    (testing "run time: unprovisionable, naming the persona and its costume; no browser opened"
      (is (= {:unprovisionable {:kind :costume-layer :persona :admin/alicia :wears :alicia-jacket}} r) (pr-str r))
      (is (= 0 @(:created h))))
    (testing "plan time: the same finding, read from the macro's own steps"
      (is (= [{:type :admin :recipe "alicia logs in" :persona :admin/alicia :wears :alicia-jacket}]
             (x/persona-wears-recipes g reg))))
    (testing "the record's row and the warning share the words"
      (let [row (result-view/login-result-text {:status :unprovisionable :unprovisionable (:unprovisionable r)})]
        (is (str/includes? row (result-view/persona-wears-said :admin/alicia :alicia-jacket)) row)
        (is (str/includes? row "the login recipe acts as :admin/alicia, who wears :alicia-jacket"))))))
