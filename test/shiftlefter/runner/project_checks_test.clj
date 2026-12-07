(ns shiftlefter.runner.project-checks-test
  "sl-aeyv (Warden pass 3, A14): `sl orient` said a project was fine where
   `sl run --dry-run` exited 2 — the projection never loaded hooks.clj or
   expectations.edn. Both now call the one group-1 check
   (`project-checks/project-files`); each case here is run on BOTH
   surfaces and must agree. And sl-03z2 (B13): a subjects glossary that
   loads EMPTY is one error naming the file, on both surfaces, never a wall
   of `known: []` lines."
  (:require [babashka.fs :as fs]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.project-context :as project-context]
            [shiftlefter.project-projection :as projection]
            [shiftlefter.runner.core :as rc]
            [shiftlefter.runner.project-checks :as project-checks]))

(defn- write! [dir rel text]
  (let [p (fs/path dir "sl" rel)]
    (fs/create-dirs (fs/parent p))
    (spit (str p) text)))

(def ^:private expectations-naming-subjects
  (str "{:expectations/version 1\n"
       " :default {:expect :denied/redirect}\n"
       " :denial-classes {:denied/redirect {:desc \"d\" :signatures {:web {:region-visible \"Login\"}}}}\n"
       " :allowed {\"Login\" :any}\n"
       " :cells [{:region \"Login\" :subject :member :expect :denied/redirect}\n"
       "         {:region \"Login\" :subject :guest :expect :denied/redirect}]}\n"))

(defn- project!
  "A small project; `overrides` maps an sl/-relative file to its text (nil
   removes it)."
  [dir overrides]
  (let [files (merge {"glossary/subjects.edn" "{:subjects {:user {:desc \"u\" :instances [:alice]}}}"
                      "glossary/intents/Login.edn"
                      "{:intent \"Login\" :location {:web {:path \"/login\"}} :elements {:email {:bindings {:web {:css \"#e\"}}}}}"
                      "steps/s.clj" "(ns s.steps (:require [shiftlefter.stepengine.registry :refer [defstep]]))\n(defstep #\"a step\" [ctx] ctx)"
                      "features/a.feature" "Feature: A\n  Scenario: s\n    Given a step\n"
                      "shiftlefter.edn" (pr-str {:runner {:step-paths ["steps/"]}
                                                 :glossaries {:subjects "glossary/subjects.edn"
                                                              :intents "glossary/intents"}
                                                 :interfaces {:web {:type :web :adapter :etaoin
                                                                    :config {:base-url "http://127.0.0.1:1"}}}
                                                 :enforcement {:untyped-stepdef :off}})}
                     overrides)]
    (doseq [[rel text] files :when text] (write! dir rel text))))

(defn- both-surfaces
  "{:orient <status> :orient-types #{..} :exit n :run-types #{..} :err s}"
  [dir]
  (let [p (projection/build-projection (project-context/resolve {:invocation-root dir})
                                       {:source :working-tree})
        cfg (str (fs/path dir "sl" "shiftlefter.edn"))
        feature (str (fs/path dir "sl" "features" "a.feature"))
        run (fn [edn?]
              (let [out (java.io.StringWriter.) err (java.io.StringWriter.)
                    r (binding [*out* out *err* err]
                        (rc/execute! {:paths [feature] :config-path cfg :dry-run true :edn edn?}))]
                {:r r :out (str out) :err (str err)}))
        console (run false)
        edn-run (run true)]
    {:orient (:status p)
     :orient-types (set (keep #(when (= :error (:severity %)) (:type %)) (:diagnostics p)))
     :orient-diags (:diagnostics p)
     :exit (-> console :r :exit-code)
     :run-types (set (map :type (get-in (edn/read-string (:out edn-run)) [:planning :errors])))
     :err (:err console)}))

(defn- in-project
  "Build the project with `overrides`, run both surfaces, hand the result to `f`."
  [overrides f]
  (let [dir (str (fs/create-temp-dir {:prefix "sl-project-checks-"}))]
    (try (project! dir overrides)
         (f (both-surfaces dir))
         (finally (fs/delete-tree dir)))))

(deftest a-clean-project-is-ok-on-both
  (in-project {}
    (fn [s]
      (is (= :ok (:orient s)) (pr-str (:orient-diags s)))
      (is (= 0 (:exit s)) (:err s)))))

(deftest orient-and-the-dry-run-agree-on-a-broken-project-file
  (doseq [[label overrides type]
          [["a hooks.clj that does not compile" {"hooks.clj" "(ns hooks)\n(undefined-fn 1)\n"} :hooks/load-failed]
           ["an unbalanced hooks.clj" {"hooks.clj" "(ns hooks\n"} :hooks/load-failed]
           ["an unreadable expectations.edn" {"expectations.edn" "{:expectations/version 1"} :expectations/unreadable]
           ["an invalid expectations.edn" {"expectations.edn" "{:default {:expect :denied/x}}"} :expectations/bad-version]
           ["a settle time not below the deadline"
            {"expectations.edn" expectations-naming-subjects
             "shiftlefter.edn" (pr-str {:runner {:step-paths ["steps/"]}
                                        :glossaries {:subjects "glossary/subjects.edn"
                                                     :intents "glossary/intents"}
                                        :timing {:deadline-ms 1000 :settle-ms 1000}
                                        :interfaces {:web {:type :web :adapter :etaoin}}
                                        :enforcement {:untyped-stepdef :off}})}
            :config/settle-leaves-no-room]]]
    (testing label
      (in-project overrides
        (fn [s]
          (is (= 2 (:exit s)) (:err s))
          (is (contains? (:run-types s) type) (pr-str (:run-types s)))
          (is (= :error (:orient s)) "orient no longer says the project is fine")
          (is (contains? (:orient-types s) type) (pr-str (:orient-types s))))))))

(deftest a-subjects-glossary-that-loads-empty-is-one-error-naming-it
  (testing "a misspelt top-level key"
    (in-project {"glossary/subjects.edn" "{:subject {:user {:desc \"u\"}}}"
                 "expectations.edn" expectations-naming-subjects}
      (fn [s]
        (is (= 2 (:exit s)))
        (is (= #{:glossary/subjects-empty} (:run-types s)))
        (is (str/includes? (:err s) "subjects.edn declares no subject types") (:err s))
        (is (str/includes? (:err s) "its top-level key is :subject; did you mean :subjects?") (:err s))
        (is (not (str/includes? (:err s) "known: []")) "no wall of known: [] lines")
        (is (= 1 (count (re-seq #"Glossary error" (:err s)))) "one line")
        (is (contains? (:orient-types s) :glossary/subjects-empty) "orient says it too"))))
  (testing "a misnamed file"
    (in-project {"glossary/subjects.edn" nil
                 "glossary/subject.edn" "{:subjects {:user {:desc \"u\"}}}"
                 "expectations.edn" expectations-naming-subjects
                 "shiftlefter.edn" (pr-str {:runner {:step-paths ["steps/"]}
                                            :glossaries {:intents "glossary/intents"}
                                            :interfaces {:web {:type :web :adapter :etaoin}}
                                            :enforcement {:untyped-stepdef :off}})}
      (fn [s]
        (is (= 2 (:exit s)))
        (is (= #{:glossary/subjects-empty} (:run-types s)))
        (is (str/includes? (:err s) "found glossary/subject.edn; did you mean subjects.edn?") (:err s))
        (is (contains? (:orient-types s) :glossary/subjects-empty))))))

(deftest the-settle-lint-reads-each-instance-s-own-interval
  ;; sl-4dih (b): the bound is deadline - 3 x interval down the executor's
  ;; timing ladder, so an interface's own :interval-ms is the one that counts
  (let [config {:timing {:deadline-ms 4000 :interval-ms 100 :settle-ms 3500}
                :interfaces {:web {:type :web :adapter :etaoin}
                             :slow {:type :web :adapter :etaoin :timing {:interval-ms 200}}
                             :api {:type :api}}}
        errs (project-checks/settle-timing-errors config "sl/shiftlefter.edn")]
    (is (= [:slow] (mapv #(keyword (re-find #"(?<=on )[a-z]+" (:message %))) errs))
        "3500 fits under 4000 - 300 on :web, not under 4000 - 600 on :slow; :api is not looked at")
    (is (= :config/settle-leaves-no-room (:type (first errs))))
    (is (= {:file "sl/shiftlefter.edn"} (:def-site (first errs))))))
