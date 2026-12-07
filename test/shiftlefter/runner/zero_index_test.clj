(ns shiftlefter.runner.zero-index-test
  "sl-zg4q (Warden pass 3, A04; Chair, section G): `should not see
   Feed.post[0]` PASSED with three posts on the page — the look read the
   invalid index as absence — and the dry run accepted it. A zero index is
   a PLANNING error: the dry run exits 2, with no browser, under every
   :unknown-object level, for the object of any step and for the drag
   TARGET. Dry run through `execute!`, as see_text_frame_test does."
  (:require [babashka.fs :as fs]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.runner.core :as rc]))

(defn- with-temp-project [f]
  (let [dir (str (fs/canonicalize (fs/create-temp-dir {:prefix "sl-zero-index-"})))]
    (try (f dir) (finally (fs/delete-tree dir)))))

(defn- spit-file [dir relative content]
  (let [target (fs/path dir relative)]
    (fs/create-dirs (fs/parent target))
    (spit (str target) content)
    (str target)))

(defn- run-captured [opts]
  (let [out (java.io.StringWriter.)
        err (java.io.StringWriter.)
        result (binding [*out* out *err* err]
                 (rc/execute! (merge {:no-color true :dry-run true} opts)))]
    {:result result :out (str out) :err (str err)}))

(defn- read-forms [out]
  (let [rdr (java.io.PushbackReader. (java.io.StringReader. out))]
    (loop [acc []]
      (let [form (edn/read {:eof ::eof} rdr)]
        (if (= ::eof form) acc (recur (conj acc form)))))))

(defn- project!
  "One feature, its steps' text in `lines`, against a Feed intent whose
   `post` element is the Warden's three-post shape."
  [dir enforcement lines]
  (let [config (cond-> {:glossaries {:intents "glossary/intents"}
                        :interfaces {:web {:type :web :adapter :etaoin}}}
                 enforcement (assoc :enforcement enforcement))]
    (spit-file dir "sl/shiftlefter.edn" (pr-str config))
    (spit-file dir "sl/glossary/intents/feed.edn"
               "{:intent \"Feed\"\n :elements {:post {:bindings {:web {:css \"article.post\"}}}}}\n")
    (spit-file dir "sl/features/feed.feature"
               (str "Feature: Feed\n  Scenario: a zero index\n"
                    (str/join (map #(str "    Then " % "\n") lines))))
    {:config (str (fs/path dir "sl" "shiftlefter.edn"))
     :feature (str (fs/path dir "sl" "features" "feed.feature"))}))

(defn- dry-run [fx]
  (let [opts {:paths [(:feature fx)] :config-path (:config fx)}
        console (run-captured opts)
        edn-run (run-captured (assoc opts :edn true))
        summary (last (read-forms (:out edn-run)))]
    {:exit (-> console :result :exit-code)
     :err (:err console)
     :errors (->> (-> summary :planning :svo-issues)
                  (filter #(= :error (:severity %)))
                  vec)}))

(deftest the-wardens-step-is-a-planning-error-with-no-browser
  (doseq [enforcement [nil {:unknown-object :off} {:all :off}]
          [step written] [[":alice should not see Feed.post[0]" "0"]
                          [":alice should not see Feed.post[-0]" "-0"]
                          [":alice should see Feed.post[0]" "0"]
                          [":alice drags Feed.post[1] to Feed.post[0]" "0"]]]
    (testing (str step " " (pr-str enforcement))
      (with-temp-project
        (fn [dir]
          (let [{:keys [exit err errors]} (dry-run (project! dir enforcement [step]))]
            (is (= 2 exit) err)
            (is (= 1 (count errors)) (pr-str errors))
            (is (str/includes? err (str "index [" written "] is invalid — intent indices are 1-based"))
                err)))))))

(deftest a-one-based-index-still-plans-clean
  (with-temp-project
    (fn [dir]
      (let [{:keys [exit err errors]} (dry-run (project! dir nil [":alice should not see Feed.post[1]"
                                                                  ":alice should see Feed.post[-1]"
                                                                  ":alice drags Feed.post[1] to Feed.post[2]"]))]
        (is (= 0 exit) err)
        (is (= [] errors))))))
