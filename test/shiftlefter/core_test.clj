(ns shiftlefter.core-test
  "Tests for CLI functionality."
  (:require
   [clojure.java.io :as jio]
   [clojure.string :as str]
   [clojure.test :refer [deftest is testing use-fixtures]]
   [clojure.tools.cli :refer [parse-opts]]
   [shiftlefter.core :as core]
   [shiftlefter.costume :as costume]
   [shiftlefter.gherkin.printer :as printer]
   [shiftlefter.gherkin.verify :as verify]
   [shiftlefter.paths :as paths]
   [shiftlefter.project-context :as project-context]
   [shiftlefter.runner.core :as runner]
   [shiftlefter.version :as version])
  (:import
   [java.net Socket]))

;; Access private functions for testing
(def find-feature-files #'core/find-feature-files)
(def check-single-file #'core/check-single-file)
(def check-files #'core/check-files)
(def format-single-file #'core/format-single-file)
(def format-files #'core/format-files)
;; user-cwd and user-path resolution live in shiftlefter.paths.
(def get-user-cwd paths/user-cwd)
(def resolve-user-path paths/resolve-user-path)
(def resolve-user-paths paths/resolve-user-paths)

;; Test fixture for temp files
(def ^:dynamic *temp-dir* nil)

(defn temp-dir-fixture [f]
  (let [dir (jio/file (System/getProperty "java.io.tmpdir")
                      (str "shiftlefter-test-" (System/currentTimeMillis)))]
    (.mkdirs dir)
    (binding [*temp-dir* dir]
      (try
        (f)
        (finally
          ;; Cleanup
          (doseq [file (file-seq dir)]
            (.delete file)))))))

(use-fixtures :each temp-dir-fixture)

(deftest find-feature-files-test
  (testing "finds .feature files in directory"
    (let [files (find-feature-files ["examples/01-validate-and-format/"])]
      (is (seq files) "should find at least one file")
      (is (every? #(str/ends-with? % ".feature") files)
          "all files should be .feature")))

  (testing "returns single file when given file path"
    (let [files (find-feature-files ["examples/01-validate-and-format/login.feature"])]
      (is (= 1 (count files)))
      (is (= "examples/01-validate-and-format/login.feature" (first files)))))

  (testing "returns empty for non-existent path"
    (let [files (find-feature-files ["nonexistent/path/"])]
      (is (empty? files))))

  (testing "skips non-.feature files"
    (let [files (find-feature-files ["deps.edn"])]
      (is (empty? files)))))

(deftest check-single-file-test
  (testing "valid file returns :ok status"
    (let [result (check-single-file "examples/01-validate-and-format/login.feature")]
      (is (= :ok (:status result)))
      (is (= "examples/01-validate-and-format/login.feature" (:path result)))))

  (testing "non-existent file returns :not-found status"
    (let [result (check-single-file "nonexistent.feature")]
      (is (= :not-found (:status result))))))

(deftest check-files-test
  (testing "canonical file returns exit-code 0"
    ;; Use a file we know is canonical (we formatted it)
    (let [result (check-files ["examples/01-validate-and-format/login.feature"])]
      (is (= 0 (:exit-code result)))
      (is (= 1 (:valid result)))
      (is (= 0 (:invalid result)))))

  (testing "file needing formatting returns exit-code 1"
    (let [path (str (jio/file *temp-dir* "needs-fmt.feature"))
          ;; Non-canonical: extra spaces, missing blank line after Feature
          content "Feature:  Test\n  Scenario: S\n    Given step\n"]
      (spit path content)
      (let [result (check-files [path])]
        (is (= 1 (:exit-code result)))
        (is (= 0 (:valid result)))
        (is (= 1 (:invalid result))))))

  (testing "file with parse errors returns exit-code 1"
    (let [path (str (jio/file *temp-dir* "parse-error.feature"))
          content "Not valid gherkin at all!!!"]
      (spit path content)
      (let [result (check-files [path])]
        (is (= 1 (:exit-code result)))
        (is (= 0 (:valid result)))
        (is (= 1 (:invalid result))))))

  (testing "non-existent path returns exit-code 2"
    (let [result (check-files ["nonexistent/"])]
      (is (= 2 (:exit-code result)))))

  (testing "empty directory returns exit-code 2"
    (let [result (check-files ["src/"])] ;; no .feature files in src
      (is (= 2 (:exit-code result)))
      (is (= 0 (:total result)))))

  (testing "multiple canonical files works"
    ;; Create two canonical files
    (let [path1 (str (jio/file *temp-dir* "canonical1.feature"))
          path2 (str (jio/file *temp-dir* "canonical2.feature"))
          content "Feature: Test\n\n  Scenario: S\n    Given step\n"]
      (spit path1 content)
      (spit path2 content)
      (let [result (check-files [path1 path2])]
        (is (= 0 (:exit-code result)))
        (is (= 2 (:valid result)))))))

;; -----------------------------------------------------------------------------
;; Format tests (--write mode)
;; -----------------------------------------------------------------------------

(deftest format-single-file-test
  (testing "formats file and returns :reformatted when content changes"
    (let [path (str (jio/file *temp-dir* "test.feature"))
          ;; Non-canonical whitespace (extra spaces)
          content "Feature:  Test\n  Scenario:  S\n    Given  step\n"]
      (spit path content)
      (let [result (format-single-file path)]
        (is (= :reformatted (:status result)))
        (is (= path (:path result)))
        ;; Verify file was actually modified
        (is (not= content (slurp path))))))

  (testing "returns :unchanged when file already canonical"
    (let [path (str (jio/file *temp-dir* "canonical.feature"))
          ;; Canonical format: blank line after Feature, 2-space indent
          content "Feature: Test\n\n  Scenario: S\n    Given step\n"]
      (spit path content)
      (let [result (format-single-file path)]
        (is (= :unchanged (:status result)))
        ;; Verify file unchanged
        (is (= content (slurp path))))))

  (testing "returns :error for files with parse errors"
    (let [path (str (jio/file *temp-dir* "invalid.feature"))
          content "Not valid gherkin at all"]
      (spit path content)
      (let [result (format-single-file path)]
        (is (= :error (:status result)))
        (is (= :parse-errors (:reason result)))
        ;; Verify file unchanged
        (is (= content (slurp path))))))

  (testing "returns :not-found for non-existent file"
    (let [result (format-single-file "/nonexistent/path.feature")]
      (is (= :not-found (:status result)))))

  (testing "refuses the destructive write when the printer would drop
            comments (the sl-q2uj backstop's positive path, sl-yynw F8)"
    (let [path (str (jio/file *temp-dir* "backstop.feature"))
          content "Feature: Test\n\n  Scenario: S\n    # mid\n    Given step\n"
          real printer/canonical]
      (spit path content)
      (with-redefs [printer/canonical
                    (fn [s] (str/replace (real s) #"(?m)^\s*#[^\n]*\n" ""))]
        (let [result (format-single-file path)]
          (is (= :skipped-comments (:status result)))
          (is (seq (:comments result)) "the refusal names the lost comments")))
      (is (= content (slurp path)) "the file is left untouched"))))

(deftest format-files-directory-test
  (testing "formats directory and returns correct counts"
    (let [file1 (str (jio/file *temp-dir* "a.feature"))
          file2 (str (jio/file *temp-dir* "b.feature"))]
      ;; One needs reformatting, one is already canonical
      (spit file1 "Feature:  Test\n  Scenario:  S\n    Given  step\n")
      (spit file2 "Feature: Test\n\n  Scenario: S\n    Given step\n")
      (let [result (format-files [(str *temp-dir*)])]
        (is (= 0 (:exit-code result)))
        (is (= 2 (:total result)))
        (is (= 1 (:reformatted result)))
        (is (= 1 (:unchanged result)))
        (is (= 0 (:errors result)))))))

(deftest format-files-with-errors-test
  (testing "returns exit-code 1 when some files have errors"
    (let [valid (str (jio/file *temp-dir* "valid.feature"))
          invalid (str (jio/file *temp-dir* "invalid.feature"))]
      (spit valid "Feature: Test\n\n  Scenario: S\n    Given step\n")
      (spit invalid "Not valid gherkin")
      (let [result (format-files [(str *temp-dir*)])]
        (is (= 1 (:exit-code result)))
        (is (= 1 (:unchanged result)))
        (is (= 1 (:errors result)))))))

(deftest format-files-edge-cases-test
  (testing "returns exit-code 2 for non-existent path"
    (let [result (format-files ["/nonexistent/path/"])]
      (is (= 2 (:exit-code result)))))

  (testing "returns exit-code 2 when no .feature files found"
    (let [result (format-files ["src/"])]
      (is (= 2 (:exit-code result))))))

(deftest format-files-idempotent-test
  (testing "idempotent - running twice gives all unchanged"
    (let [path (str (jio/file *temp-dir* "idem.feature"))
          content "Feature:  Test\n  Scenario:  S\n    Given  step\n"]
      (spit path content)
      ;; First run reformats
      (let [r1 (format-files [(str *temp-dir*)])]
        (is (= 1 (:reformatted r1))))
      ;; Second run should be unchanged
      (let [r2 (format-files [(str *temp-dir*)])]
        (is (= 0 (:reformatted r2)))
        (is (= 1 (:unchanged r2)))))))

;; -----------------------------------------------------------------------------
;; Path Resolution tests (for PATH-based usage)
;; -----------------------------------------------------------------------------

;; get-user-cwd behavior is covered by shiftlefter.paths-test/user-cwd-test.

(deftest resolve-user-path-test
  (testing "absolute paths returned unchanged"
    (is (= "/absolute/path/file.feature"
           (resolve-user-path "/absolute/path/file.feature")))
    (is (= "/tmp/test.feature"
           (resolve-user-path "/tmp/test.feature"))))

  (testing "relative paths resolved against user CWD"
    (let [resolved (resolve-user-path "relative/path.feature")
          user-cwd (get-user-cwd)]
      ;; Should start with the user CWD
      (is (str/starts-with? resolved user-cwd))
      ;; Should end with the relative path
      (is (str/ends-with? resolved "relative/path.feature"))))

  (testing "current directory reference works"
    (let [resolved (resolve-user-path "./file.feature")
          user-cwd (get-user-cwd)]
      (is (str/starts-with? resolved user-cwd))))

  (testing "simple filename resolves to CWD"
    (let [resolved (resolve-user-path "smoke.feature")
          user-cwd (get-user-cwd)]
      (is (str/starts-with? resolved user-cwd))
      (is (str/ends-with? resolved "smoke.feature")))))

(deftest resolve-user-paths-test
  (testing "resolves multiple paths"
    (let [resolved (resolve-user-paths ["file1.feature" "/absolute/file2.feature" "dir/file3.feature"])
          user-cwd (get-user-cwd)]
      (is (= 3 (count resolved)))
      ;; First: relative -> resolved
      (is (str/starts-with? (first resolved) user-cwd))
      (is (str/ends-with? (first resolved) "file1.feature"))
      ;; Second: absolute -> unchanged
      (is (= "/absolute/file2.feature" (second resolved)))
      ;; Third: relative with dir -> resolved
      (is (str/starts-with? (nth resolved 2) user-cwd))))

  (testing "empty list returns empty"
    (is (= [] (resolve-user-paths []))))

  (testing "handles nil gracefully"
    (is (= [] (resolve-user-paths nil)))))

;; -----------------------------------------------------------------------------
;; Unknown flag rejection tests (Step 4)
;; -----------------------------------------------------------------------------

(deftest test-unknown-flags-produce-errors
  (testing "Unknown flags generate parse errors"
    (let [parsed (parse-opts ["--unknown-flag" "file.feature"] core/cli-options)]
      (is (seq (:errors parsed))
          "parse-opts should report errors for unknown flags")))

  (testing "Single unknown short flag"
    (let [parsed (parse-opts ["-x" "file.feature"] core/cli-options)]
      (is (seq (:errors parsed)))))

  (testing "Mix of known and unknown flags"
    (let [parsed (parse-opts ["--verbose" "--nonexistent" "file.feature"] core/cli-options)]
      (is (seq (:errors parsed))
          "unknown flag among valid flags should still error")
      (is (:verbose (:options parsed))
          "valid flags should still parse"))))

(deftest test-max-parallel-flag
  ;; sl-q9wp DP4: --max-parallel N, malformed values ride the usage-error path.
  (testing "valid value parses to a positive int"
    (let [parsed (parse-opts ["--max-parallel" "4" "file.feature"] core/cli-options)]
      (is (empty? (:errors parsed)))
      (is (= 4 (get-in parsed [:options :max-parallel])))))
  (testing "absent flag leaves the option unset (config/default decides)"
    (let [parsed (parse-opts ["file.feature"] core/cli-options)]
      (is (nil? (get-in parsed [:options :max-parallel])))))
  (testing "zero, negative, and non-numeric values are usage errors"
    (doseq [bad ["0" "-2" "three" "2.5"]]
      (let [parsed (parse-opts ["--max-parallel" bad "file.feature"] core/cli-options)]
        (is (seq (:errors parsed)) (str "--max-parallel " bad))))))

(deftest test-capture-flag
  ;; sl-3q9r: --capture kind=policy,... — malformed values ride the
  ;; usage-error path (exit 1), like --max-parallel.
  (testing "valid spec parses to a policy map"
    (let [parsed (parse-opts ["--capture" "screenshot=on-failure,console=never"
                              "file.feature"] core/cli-options)]
      (is (empty? (:errors parsed)))
      (is (= {:screenshot :on-failure :console :never}
             (get-in parsed [:options :capture])))))
  (testing "absent flag leaves the option unset (config mirror decides)"
    (let [parsed (parse-opts ["file.feature"] core/cli-options)]
      (is (nil? (get-in parsed [:options :capture])))))
  (testing "unknown kinds parse (open set — resolution warns, never errors)"
    (let [parsed (parse-opts ["--capture" "message-log=every-step" "file.feature"]
                             core/cli-options)]
      (is (empty? (:errors parsed)))))
  (testing "malformed specs are usage errors"
    (doseq [bad ["screenshot" "screenshot=" "screenshot=sometimes"
                 "screenshot=on-failure,console" "=never"]]
      (let [parsed (parse-opts ["--capture" bad "file.feature"] core/cli-options)]
        (is (seq (:errors parsed)) (str "--capture " bad))))))

(deftest test-valid-flags-no-errors
  (testing "Known run flags produce no errors"
    (let [parsed (parse-opts ["--dry-run" "--verbose" "--edn" "file.feature"] core/cli-options)]
      (is (empty? (:errors parsed)))))

  (testing "Known fmt flags produce no errors"
    (let [parsed (parse-opts ["--check" "--edn" "file.feature"] core/cli-options)]
      (is (empty? (:errors parsed)))))

  (testing "-c and --config select explicit config"
    (let [short-parsed (parse-opts ["-c" "shiftlefter.edn" "file.feature"] core/cli-options)
          long-parsed (parse-opts ["--config" "shiftlefter.edn" "file.feature"] core/cli-options)]
      (is (empty? (:errors short-parsed)))
      (is (= "shiftlefter.edn" (get-in short-parsed [:options :config])))
      (is (empty? (:errors long-parsed)))
      (is (= "shiftlefter.edn" (get-in long-parsed [:options :config])))))

  (testing "-n and --dry-run are the same flag (sl-mgmw: the do-nothing letter; -d stays free — it would read as daemon)"
    (let [short-parsed (parse-opts ["-n" "file.feature"] core/cli-options)
          long-parsed (parse-opts ["--dry-run" "file.feature"] core/cli-options)]
      (is (empty? (:errors short-parsed)))
      (is (true? (get-in short-parsed [:options :dry-run])))
      (is (empty? (:errors long-parsed)))
      (is (true? (get-in long-parsed [:options :dry-run])))
      (is (seq (:errors (parse-opts ["-d" "file.feature"] core/cli-options)))
          "-d is not a flag")))

  (testing "--config-path is not a public flag"
    (let [parsed (parse-opts ["--config-path" "shiftlefter.edn" "file.feature"] core/cli-options)]
      (is (seq (:errors parsed)))))

  (testing "-c no longer means fmt check"
    (let [parsed (parse-opts ["fmt" "-c" "path/to/config.edn" "file.feature"] core/cli-options)]
      (is (empty? (:errors parsed)))
      (is (= "path/to/config.edn" (get-in parsed [:options :config])))
      (is (not (:check (:options parsed))))))

  (testing "-v and --verbose select verbose, not version"
    (doseq [flag ["-v" "--verbose"]]
      (let [parsed (parse-opts [flag "file.feature"] core/cli-options)]
        (is (empty? (:errors parsed)))
        (is (:verbose (:options parsed)))
        (is (not (:version (:options parsed)))))))

  (testing "-v is counted (sl-jima): absent stays absent, -v is 1, -vv / -v -v / --verbose --verbose are 2, -vh groups"
    (is (not (contains? (:options (parse-opts ["file.feature"] core/cli-options)) :verbose)))
    (is (= 1 (:verbose (:options (parse-opts ["-v" "file.feature"] core/cli-options)))))
    (doseq [args [["-vv"] ["-v" "-v"] ["--verbose" "--verbose"] ["-v" "--verbose"]]]
      (let [parsed (parse-opts (conj args "file.feature") core/cli-options)]
        (is (empty? (:errors parsed)) (pr-str args))
        (is (= 2 (:verbose (:options parsed))) (pr-str args))))
    (let [parsed (parse-opts ["-vh"] core/cli-options)]
      (is (empty? (:errors parsed)))
      (is (= 1 (:verbose (:options parsed))))
      (is (true? (:help (:options parsed))))))

  (testing "--version is long-only"
    (let [parsed (parse-opts ["--version"] core/cli-options)]
      (is (empty? (:errors parsed)))
      (is (:version (:options parsed)))))

  (testing "Known fuzz flags produce no errors"
    (let [parsed (parse-opts ["--trials" "100" "--seed" "42" "--preset" "smoke"] core/cli-options)]
      (is (empty? (:errors parsed)))))

  (testing "--no-color flag is recognized"
    (let [parsed (parse-opts ["--no-color" "file.feature"] core/cli-options)]
      (is (empty? (:errors parsed)))
      (is (:no-color (:options parsed)))))

  (testing "--mode flag is recognized"
    (let [parsed (parse-opts ["--mode" "parse" "file.feature"] core/cli-options)]
      (is (empty? (:errors parsed)))
      (is (= "parse" (:mode (:options parsed))))))

  (testing "--tags parses to a normalized tag set (sl-i608)"
    (let [parsed (parse-opts ["--tags" "smoke,@wip" "file.feature"] core/cli-options)]
      (is (empty? (:errors parsed)))
      (is (= #{"@smoke" "@wip"} (:tags (:options parsed))))))

  (testing "--skip-tags parses to a normalized tag set"
    (let [parsed (parse-opts ["--skip-tags" "@broken" "file.feature"] core/cli-options)]
      (is (empty? (:errors parsed)))
      (is (= #{"@broken"} (:skip-tags (:options parsed))))))

  (testing "repeated --tags union"
    (let [parsed (parse-opts ["--tags" "a" "--tags" "b,c" "file.feature"] core/cli-options)]
      (is (empty? (:errors parsed)))
      (is (= #{"@a" "@b" "@c"} (:tags (:options parsed))))))

  (testing "malformed --tags values produce errors"
    (doseq [bad ["" " , " "has space"]]
      (let [parsed (parse-opts ["--tags" bad "file.feature"] core/cli-options)]
        (is (seq (:errors parsed))
            (str "--tags " (pr-str bad) " should be rejected"))))))

;; -----------------------------------------------------------------------------
;; CLI→runner integration tests (Step 3)
;; -----------------------------------------------------------------------------

(deftest test-run-cmd-tag-filter-opt
  (testing "--tags/--skip-tags compose into the :tag-filter execute! opt (sl-i608)"
    (let [captured (atom nil)]
      (with-redefs [runner/execute!
                    (fn [opts] (reset! captured opts) {:exit-code 0})]
        (core/run-cmd ["file.feature"] {:tags #{"@fast"} :skip-tags #{"@wip"}})
        (is (= {:include #{"@fast"} :exclude #{"@wip"}} (:tag-filter @captured)))
        (core/run-cmd ["file.feature"] {:tags #{"@fast"}})
        (is (= {:include #{"@fast"}} (:tag-filter @captured)))
        (core/run-cmd ["file.feature"] {})
        (is (nil? (:tag-filter @captured))
            "no flags => no :tag-filter key at all")))))

(deftest test-skip-denials-flag
  (testing "--skip-denials parses as a boolean flag (sl-beaw, F1)"
    (let [parsed (parse-opts ["--skip-denials" "file.feature"] core/cli-options)]
      (is (empty? (:errors parsed)))
      (is (true? (:skip-denials (:options parsed))))))
  (testing "run-cmd hands it to execute! as :skip-denials"
    (let [captured (atom nil)]
      (with-redefs [runner/execute!
                    (fn [opts] (reset! captured opts) {:exit-code 0})]
        (core/run-cmd ["file.feature"] {:skip-denials true})
        (is (true? (:skip-denials @captured)))
        (core/run-cmd ["file.feature"] {})
        (is (nil? (:skip-denials @captured)))))))

(deftest test-take-costume-flag
  (testing "--take-costume parses as a repeatable set of costume names (sl-3j7c)"
    (let [parsed (parse-opts ["--take-costume" "alice" "--take-costume" "bob" "f.feature"] core/cli-options)]
      (is (empty? (:errors parsed)))
      (is (= #{:alice :bob} (:take-costume (:options parsed))))))
  (testing "a value that is not a costume name is refused"
    (is (seq (:errors (parse-opts ["--take-costume" "a b"] core/cli-options)))))
  (testing "run-cmd hands it to execute! as :take-costumes"
    (let [captured (atom nil)]
      (with-redefs [runner/execute! (fn [opts] (reset! captured opts) {:exit-code 0})]
        (core/run-cmd ["file.feature"] {:take-costume #{:alice}})
        (is (= #{:alice} (:take-costumes @captured)))
        (core/run-cmd ["file.feature"] {})
        (is (nil? (:take-costumes @captured)))))))

(deftest test-run-cmd-dry-run
  (testing "--dry-run reaches runner and returns without executing"
    ;; Use a valid feature file but no step defs — dry-run should
    ;; still work (it binds steps, finds undefined, reports)
    (let [exit-code (core/run-cmd
                     ["examples/01-validate-and-format/login.feature"]
                     {:dry-run true :edn true})]
      ;; Exit code 0 (all bound) or 2 (undefined steps) — NOT crash (3)
      (is (contains? #{0 2} exit-code)
          (str "dry-run should not crash, got exit code: " exit-code)))))

(deftest test-run-cmd-config-path
  (testing "--config-path reaches runner via test fixture"
    ;; Pass a valid config file and a feature file
    (let [exit-code (core/run-cmd
                     ["examples/01-validate-and-format/login.feature"]
                     {:config-path "test/fixtures/config/minimal.edn"
                      :dry-run true :edn true})]
      ;; Should not crash
      (is (contains? #{0 2} exit-code)
          (str "config-path should reach runner without crash, got: " exit-code)))))

(deftest test-run-cmd-edn-output
  (testing "--edn produces EDN output to stdout"
    (let [output (with-out-str
                   (core/run-cmd
                    ["examples/01-validate-and-format/login.feature"]
                    {:dry-run true :edn true}))]
      ;; EDN output should be parseable
      (when (seq output)
        (is (map? (read-string output))
            "EDN output should be a valid map")))))

(deftest test-run-cmd-verbose-no-crash
  (testing "--verbose doesn't crash"
    (let [exit-code (core/run-cmd
                     ["examples/01-validate-and-format/login.feature"]
                     {:dry-run true :verbose true :edn true})]
      (is (contains? #{0 2} exit-code)))))

(deftest test-run-cmd-no-color-no-crash
  (testing "--no-color doesn't crash"
    (let [exit-code (core/run-cmd
                     ["examples/01-validate-and-format/login.feature"]
                     {:dry-run true :no-color true :edn true})]
      (is (contains? #{0 2} exit-code)))))

;; -----------------------------------------------------------------------------
;; dispatch tests (sl-uaq) — exit codes WITHOUT exiting the JVM
;; -----------------------------------------------------------------------------

(deftest dispatch-test
  (testing "--help prints usage and returns 0 (no System/exit)"
    ;; Pre-de-exit this couldn't be tested because -main called System/exit
    ;; on most branches; dispatch returns the code so we can assert it directly.
    (let [out (with-out-str (let [code (core/dispatch ["--help"])]
                              (is (= 0 code))))]
      (is (str/includes? out "Usage:"))
      (is (str/includes? out "sl repl"))
      (is (str/includes? out "sl agent-doc [topic]"))
      (is (str/includes? out "-c FILE|--config FILE"))
      (is (not (str/includes? out "--config-path")))))

  (testing "--version prints version and bypasses project context"
    (let [called? (atom false)
          out (with-out-str
                (with-redefs [project-context/resolve (fn [& _]
                                                        (reset! called? true)
                                                        (throw (ex-info "unexpected context resolution" {})))
                              version/version (constantly "9.8.7-test")]
                  (let [code (core/dispatch ["--version"])]
                    (is (= 0 code)))))]
      (is (= "9.8.7-test\n" out))
      (is (false? @called?))))

  (testing "run -c normalizes public config flag to internal config-path"
    (let [captured (atom nil)
          code (with-redefs [project-context/resolve (fn [opts]
                                                       (reset! captured opts)
                                                       {:project-root "."
                                                        :config-root "."
                                                        :config-path (:config-path opts)
                                                        :config-source :explicit
                                                        :diagnostics []})
                            core/run-cmd (fn [_paths opts _project-context]
                                           (is (= "test/fixtures/config/minimal.edn"
                                                  (:config opts)))
                                           (is (= "test/fixtures/config/minimal.edn"
                                                  (:config-path opts)))
                                           0)]
                 (core/dispatch ["run" "-c" "test/fixtures/config/minimal.edn"
                                 "examples/01-validate-and-format/login.feature"]))]
      (is (= 0 code))
      (is (= {:config-path "test/fixtures/config/minimal.edn"} @captured))))

  (testing "parse error returns 2 (un-runnable invocation, sl-7c7i) and
            writes to *err*"
    (let [err (java.io.StringWriter.)
          code (binding [*err* err] (core/dispatch ["--bogus-flag"]))]
      (is (= 2 code))
      (is (str/includes? (str err) "Use --help for usage."))))

  (testing "run --dry-run with --html/--junit-xml PROCEEDS (sl-a7sx, Warden
            W23 — Chair ruling 09-03 reversing sl-7dq5 F8's exit-2 refusal):
            exit 0, the success line, ONE stderr line naming both reports as
            not written, and no file — flag and config mirror now agree"
    (let [html (str (jio/file *temp-dir* "r.html"))
          junit (str (jio/file *temp-dir* "out.xml"))
          out  (java.io.StringWriter.)
          err  (java.io.StringWriter.)
          code (binding [*out* out *err* err]
                 (core/dispatch ["run" "--dry-run"
                                 "-c" "test/fixtures/config/minimal.edn"
                                 "--step-paths" "test/fixtures/steps"
                                 "--html" html "--junit-xml" junit
                                 "test/fixtures/features/simple.feature"]))
          notices (filter #(str/starts-with? % "dry run: report(s) not written")
                          (str/split-lines (str err)))]
      (is (= 0 code))
      (is (str/includes? (str err) "bound successfully (dry run)"))
      (is (= 1 (count notices)) "exactly one notice line")
      (is (str/includes? (first notices) (str "html " html)))
      (is (str/includes? (first notices) (str "junit-xml " junit)))
      (is (not (str/includes? (str err) "cannot combine")) "the refusal is retired")
      (is (not (.exists (jio/file html))))
      (is (not (.exists (jio/file junit))))))

  (testing "unknown command returns 2, hint on *err*, stdout clean (sl-von)"
    (let [out  (java.io.StringWriter.)
          err  (java.io.StringWriter.)
          code (binding [*out* out *err* err] (core/dispatch ["totally-unknown"]))]
      (is (= 2 code) "unknown command is a usage error (2), not success (0)")
      (is (= "" (str out)) "stdout stays clean for machine consumers")
      (is (str/includes? (str err) "Unknown command"))))

  (testing "repl branch returns the :repl sentinel without blocking"
    ;; The whole point: dispatch must NOT launch the (blocking) REPL — -main does.
    (is (= :repl (core/dispatch ["repl"]))))

  (testing "agent-doc defaults to overview and bypasses project context"
    (let [called? (atom false)
          out (with-out-str
                (with-redefs [project-context/resolve (fn [& _]
                                                        (reset! called? true)
                                                        (throw (ex-info "unexpected context resolution" {})))]
                  (is (= 0 (core/dispatch ["agent-doc"])))))]
      (is (str/includes? out "# ShiftLefter Agent Overview"))
      (is (false? @called?))))

  (testing "agent-doc --list prints available topics"
    (let [out (with-out-str
                (is (= 0 (core/dispatch ["agent-doc" "--list"]))))]
      (is (str/includes? out "Available agent-doc topics:"))
      (is (str/includes? out "vocabulary"))))

  (testing "agent-doc missing topic writes to stderr and returns 1"
    (let [out (java.io.StringWriter.)
          err (java.io.StringWriter.)
          code (binding [*out* out
                         *err* err]
                 (core/dispatch ["agent-doc" "missing"]))]
      (is (= 1 code))
      (is (= "" (str out)))
      (is (str/includes? (str err) "Unknown agent-doc topic: missing"))))

  (testing "fmt --check returns 0 for canonical, 1 for non-canonical"
    ;; Bind *out* to a sink so we keep the return value (with-out-str discards it).
    (let [good (str (jio/file *temp-dir* "good.feature"))
          bad  (str (jio/file *temp-dir* "bad.feature"))]
      (spit good "Feature: T\n\n  Scenario: S\n    Given step\n")
      (spit bad  "Feature:  T\n  Scenario: S\n    Given step\n")
      (binding [*out* (java.io.StringWriter.)]
        (is (= 0 (core/dispatch ["fmt" "--check" good])))
        (is (= 1 (core/dispatch ["fmt" "--check" bad]))))))

  (testing "run --dry-run reaches the runner and returns a real exit code"
    (let [code (binding [*out* (java.io.StringWriter.)]
                 (core/dispatch ["run" "--dry-run" "--edn"
                                 "examples/01-validate-and-format/login.feature"]))]
      ;; 0 (all bound) or 2 (undefined steps) — never the crash code 3.
      (is (contains? #{0 2} code))))

  (testing "verify outside the framework repo exits 2, notice on *err* (sl-5b18)"
    ;; Was a silent green: :skip mapped to exit 0 with the notice on stdout,
    ;; so scripting `sl verify` into a consumer project's CI always passed.
    (let [skip-result {:status :skip
                       :message "Not in ShiftLefter project directory. sl verify is a development tool."
                       :checks [] :failures []
                       :summary {:total 0 :passed 0 :failed 0}}]
      (with-redefs [verify/run-checks (constantly skip-result)]
        (let [out  (java.io.StringWriter.)
              err  (java.io.StringWriter.)
              code (binding [*out* out *err* err] (core/dispatch ["verify"]))]
          (is (= 2 code) "skip is the un-runnable-invocation code, not success")
          (is (= "" (str out)) "stdout stays clean in human mode")
          (is (str/includes? (str err) "development tool")))
        (testing "--edn keeps the EDN result on stdout, still exits 2"
          (let [out  (java.io.StringWriter.)
                code (binding [*out* out] (core/dispatch ["verify" "--edn"]))]
            (is (= 2 code))
            (is (str/includes? (str out) ":skip"))))))))

;; -----------------------------------------------------------------------------
;; Audit completeness test (Step 6)
;; -----------------------------------------------------------------------------

(deftest test-all-runner-opts-have-cli-flags
  (testing "Every execute! opt key has a corresponding CLI flag or is positional"
    (let [;; Keys that execute! documents in its docstring
          runner-keys #{:paths :config-path :step-paths :dry-run :edn :verbose :no-color}
          ;; Extract long flag names from cli-options, normalize to keywords
          cli-long-flags (->> core/cli-options
                              (map second)  ;; long flag string e.g. "--dry-run"
                              (remove nil?)
                              (map #(-> %
                                        (str/replace #" .*" "")    ;; strip arg placeholders
                                        (str/replace #"^--" "")))  ;; strip --
                              set)
          ;; :paths comes from positional arguments, not flags
          positional-keys #{:paths}
          covered-keys (-> (into positional-keys
                                  (map keyword cli-long-flags))
                           (conj :config-path))]
      (doseq [k runner-keys]
        (is (contains? covered-keys k)
            (str "Runner opt :" (name k) " has no CLI flag or positional source"))))))

;; -----------------------------------------------------------------------------
;; REPL command tests (WI-033.017)
;; -----------------------------------------------------------------------------

(deftest test-repl-cli-options-parse
  (testing "--nrepl flag parses correctly"
    (let [parsed (parse-opts ["repl" "--nrepl"] core/cli-options)]
      (is (empty? (:errors parsed)))
      (is (true? (:nrepl (:options parsed))))))

  (testing "--port flag parses correctly"
    (let [parsed (parse-opts ["repl" "--nrepl" "--port" "7888"] core/cli-options)]
      (is (empty? (:errors parsed)))
      (is (= 7888 (:port (:options parsed))))))

  (testing "repl with no flags parses without errors"
    (let [parsed (parse-opts ["repl"] core/cli-options)]
      (is (empty? (:errors parsed)))
      (is (= "repl" (first (:arguments parsed)))))))

(deftest test-help-text-includes-repl
  (testing "help text mentions sl repl"
    ;; We can't call -main --help because it calls System/exit.
    ;; Instead, test that the --help branch's string literal contains repl info.
    ;; The help text is the string in -main's (:help options) branch.
    ;; We verify the cli-options include the repl-related flags.
    (let [cli-flag-names (->> core/cli-options
                              (map second)
                              (remove nil?)
                              set)]
      (is (contains? cli-flag-names "--nrepl")
          "cli-options should include --nrepl")
      (is (some #(str/starts-with? % "--port") cli-flag-names)
          "cli-options should include --port"))))

(deftest test-nrepl-server-starts-and-accepts-connection
  (testing "nREPL server starts on specified port and accepts connections"
    ;; Start nREPL server in a future so we can test against it
    (require 'nrepl.server 'cider.nrepl)
    (let [start-server (resolve 'nrepl.server/start-server)
          stop-server (resolve 'nrepl.server/stop-server)
          default-handler (resolve 'nrepl.server/default-handler)
          cider-mw-vec @(resolve 'cider.nrepl/cider-middleware)
          handler (apply default-handler (map requiring-resolve cider-mw-vec))
          server (start-server :port 0 :handler handler)
          port (:port server)]
      (try
        (is (pos? port) "Server should be running on a port")
        ;; Verify we can connect
        (let [socket (Socket. "localhost" port)]
          (is (.isConnected socket) "Should be able to connect to nREPL server")
          (.close socket))
        (finally
          (stop-server server))))))

(deftest test-nrepl-server-evaluates-expressions
  (testing "nREPL server can evaluate Clojure expressions"
    (require 'nrepl.server 'nrepl.core 'cider.nrepl)
    (let [start-server (resolve 'nrepl.server/start-server)
          stop-server (resolve 'nrepl.server/stop-server)
          default-handler (resolve 'nrepl.server/default-handler)
          cider-mw-vec @(resolve 'cider.nrepl/cider-middleware)
          nrepl-connect (resolve 'nrepl.core/connect)
          nrepl-client (resolve 'nrepl.core/client)
          nrepl-message (resolve 'nrepl.core/message)
          handler (apply default-handler (map requiring-resolve cider-mw-vec))
          server (start-server :port 0 :handler handler)
          port (:port server)]
      (try
        (with-open [conn (nrepl-connect :port port)]
          (let [client (nrepl-client conn 5000)
                responses (nrepl-message client {:op "eval" :code "(+ 1 2)"})]
            (is (some #(= "3" (:value %)) responses)
                "Should evaluate (+ 1 2) to 3")))
        (finally
          (stop-server server))))))

(deftest test-nrepl-cider-middleware-available
  (testing "CIDER middleware is loaded and operational"
    (require 'nrepl.server 'nrepl.core 'cider.nrepl)
    (let [start-server (resolve 'nrepl.server/start-server)
          stop-server (resolve 'nrepl.server/stop-server)
          default-handler (resolve 'nrepl.server/default-handler)
          cider-mw-vec @(resolve 'cider.nrepl/cider-middleware)
          nrepl-connect (resolve 'nrepl.core/connect)
          nrepl-client (resolve 'nrepl.core/client)
          nrepl-message (resolve 'nrepl.core/message)
          handler (apply default-handler (map requiring-resolve cider-mw-vec))
          server (start-server :port 0 :handler handler)
          port (:port server)]
      (try
        (with-open [conn (nrepl-connect :port port)]
          (let [client (nrepl-client conn 5000)
                responses (nrepl-message client {:op "describe"})
                ops (->> responses
                         (mapcat #(keys (:ops %)))
                         set)]
            ;; CIDER middleware should add ops like "complete", "info", etc.
            (is (contains? ops :complete)
                "CIDER middleware should provide 'complete' op")
            (is (contains? ops :info)
                "CIDER middleware should provide 'info' op")))
        (finally
          (stop-server server))))))

;; -----------------------------------------------------------------------------
;; REPL Namespace Availability (WI-033.023)
;; -----------------------------------------------------------------------------

(deftest test-repl-namespace-loads
  (testing "shiftlefter.repl namespace loads and key public vars exist"
    (require 'shiftlefter.repl)
    (let [publics (ns-publics 'shiftlefter.repl)
          pub-names (set (keys publics))]
      ;; Core REPL functions should be available
      (is (contains? pub-names 'run) "run should be public in shiftlefter.repl")
      (is (contains? pub-names 'step) "step should be public in shiftlefter.repl")
      (is (contains? pub-names 'as) "as should be public in shiftlefter.repl")
      (is (contains? pub-names 'ctx) "ctx should be public in shiftlefter.repl")
      (is (contains? pub-names 'reset-ctx!) "reset-ctx! should be public in shiftlefter.repl")
      ;; Should have a reasonable number of public vars (currently 32)
      (is (>= (count publics) 20)
          (str "Expected 20+ public vars, got " (count publics))))))

;; -----------------------------------------------------------------------------
;; sl costume CLI dispatch (sl-rnm)
;; -----------------------------------------------------------------------------

(defn- silent-costume-cmd
  "Run costume-cmd with stdout/stderr suppressed; returns the exit code."
  [arguments options]
  (binding [*out* (java.io.StringWriter.)
            *err* (java.io.StringWriter.)]
    (core/costume-cmd arguments options)))

(deftest costume-cmd-launch-and-close-test
  ;; sl-3j7c: relaunch is renamed launch (no alias); close is new.
  (testing "launch dispatches to launch-costume! naming the door"
    (let [called (atom nil)]
      (with-redefs [costume/launch-costume! (fn [n opts] (reset! called [n opts])
                                              {:status :launched :costume n :port 51234 :pid 1})]
        (is (= 0 (silent-costume-cmd ["costume" "launch" "x"] {})))
        (is (= [:x {:opened-via "sl costume launch"}] @called)))))
  (testing "relaunch is gone: usage, exit 2"
    (is (= 2 (silent-costume-cmd ["costume" "relaunch" "x"] {}))))
  (testing "close dispatches to close-costume!; an error is exit 1"
    (with-redefs [costume/close-costume! (fn [n] {:status :closed :costume n :pid 9})]
      (is (= 0 (silent-costume-cmd ["costume" "close" "x"] {}))))
    (with-redefs [costume/close-costume! (fn [_] {:error {:type :costume/not-ours :message "no"}})]
      (is (= 1 (silent-costume-cmd ["costume" "close" "x"] {})))))
  (testing "close without a name is usage"
    (is (= 2 (silent-costume-cmd ["costume" "close"] {})))))

(deftest costume-cmd-init-test
  (testing "init dispatches to init-costume! and returns 0 on success"
    (let [called (atom nil)]
      (with-redefs [costume/init-costume! (fn [n opts]
                                            (reset! called [n opts])
                                            {:status :launched :costume n :port 9300 :pid 1})]
        (is (= 0 (silent-costume-cmd ["costume" "init" "x"] {})))
        (is (= [:x {:opened-via "sl costume init"}] @called) "name coerced to keyword, no chrome-path; custody names the door (sl-3j7c)"))))
  (testing "--chrome-path is threaded into init-costume! opts"
    (let [called (atom nil)]
      (with-redefs [costume/init-costume! (fn [n opts]
                                            (reset! called [n opts])
                                            {:status :launched :costume n :port 9300 :pid 1})]
        (is (= 0 (silent-costume-cmd ["costume" "init" "x"] {:chrome-path "/opt/chrome"})))
        (is (= [:x {:chrome-path "/opt/chrome" :opened-via "sl costume init"}] @called)))))
  (testing "init without a name returns 2 (usage, sl-7c7i) and does not provision"
    (let [called (atom false)]
      (with-redefs [costume/init-costume! (fn [_ _] (reset! called true) {:status :launched})]
        (is (= 2 (silent-costume-cmd ["costume" "init"] {})))
        (is (false? @called)))))
  (testing "init returns 1 when init-costume! errors"
    (with-redefs [costume/init-costume! (fn [_ _] {:error {:type :costume/already-exists
                                                           :message "exists"}})]
      (is (= 1 (silent-costume-cmd ["costume" "init" "x"] {}))))))

(deftest costume-cmd-list-test
  (testing "list dispatches to list-costumes and returns 0"
    (let [called (atom false)]
      (with-redefs [costume/list-costumes (fn [] (reset! called true)
                                            [{:name "x" :status :alive :port 9300 :pid 1}])]
        (is (= 0 (silent-costume-cmd ["costume" "list"] {})))
        (is (true? @called)))))
  (testing "list returns 0 even when empty"
    (with-redefs [costume/list-costumes (fn [] [])]
      (is (= 0 (silent-costume-cmd ["costume" "list"] {}))))))

(deftest costume-cmd-destroy-test
  (testing "destroy dispatches to destroy-costume! (no force by default) and returns 0 on success"
    (let [called (atom nil)]
      (with-redefs [costume/destroy-costume! (fn [n opts] (reset! called [n opts])
                                               {:status :destroyed :costume n})]
        (is (= 0 (silent-costume-cmd ["costume" "destroy" "x"] {})))
        (is (= [:x {:force false}] @called)))))
  (testing "destroy threads --force through as {:force true} (sl-7q7w)"
    (let [called (atom nil)]
      (with-redefs [costume/destroy-costume! (fn [n opts] (reset! called [n opts])
                                               {:status :destroyed :costume n})]
        (is (= 0 (silent-costume-cmd ["costume" "destroy" "x"] {:force true})))
        (is (= [:x {:force true}] @called)))))
  (testing "destroy without a name returns 2 (usage, sl-7c7i) and does not call destroy-costume!"
    (let [called (atom false)]
      (with-redefs [costume/destroy-costume! (fn [_ _] (reset! called true) {:status :destroyed})]
        (is (= 2 (silent-costume-cmd ["costume" "destroy"] {})))
        (is (false? @called)))))
  (testing "destroy returns 1 when destroy-costume! errors"
    (with-redefs [costume/destroy-costume! (fn [_ _] {:error {:type :costume/not-found
                                                              :message "no such costume"}})]
      (is (= 1 (silent-costume-cmd ["costume" "destroy" "x"] {})))))
  (testing "browser-live refusal renders the --force rerun hint on stderr (sl-7q7w)"
    (with-redefs [costume/destroy-costume!
                  (fn [_ _] {:error {:type :costume/browser-live
                                     :message "Costume x's browser is still running"}})]
      (let [err (java.io.StringWriter.)
            code (binding [*out* (java.io.StringWriter.)
                           *err* err]
                   (core/costume-cmd ["costume" "destroy" "x"] {}))]
        (is (= 1 code))
        (is (str/includes? (str err) "sl costume destroy x --force"))))))

(deftest costume-cmd-unknown-subcommand-test
  (testing "missing or unknown subcommand returns 2 (usage, sl-7c7i)"
    (is (= 2 (silent-costume-cmd ["costume"] {})))
    (is (= 2 (silent-costume-cmd ["costume" "bogus"] {})))))

(deftest dry-run-is-refused-on-every-command-but-run
  ;; sl-kp3v (Warden B06): -n was parsed globally and honoured by run only,
  ;; so `sl fmt --write -n` rewrote the file.
  (let [f (str (jio/file *temp-dir* "messy.feature"))
        messy "Feature:   Messy\n   Scenario:    s\n  Given   x\n"]
    (spit f messy)
    (doseq [args [["fmt" "--write" "-n" f]
                  ["fmt" "--check" "--dry-run" f]
                  ["orient" "-n"]
                  ["costume" "list" "-n"]
                  ["doctor" "-n"]
                  ["nonsense" "-n"]]]
      (let [err (java.io.StringWriter.)
            code (binding [*out* (java.io.StringWriter.) *err* err] (core/dispatch args))]
        (is (= 2 code) (pr-str args))
        (is (str/includes? (str err) "dry run") (pr-str args))))
    (is (= messy (slurp f)) "the file was not rewritten"))
  (testing "--help and --version still answer"
    (binding [*out* (java.io.StringWriter.)]
      (is (= 0 (core/dispatch ["--help" "-n"])))
      (is (= 0 (core/dispatch ["--version" "-n"])))))
  (testing "run -n still dry-runs"
    (let [code (binding [*out* (java.io.StringWriter.) *err* (java.io.StringWriter.)]
                 (core/dispatch ["run" "-n" "-c" "test/fixtures/config/minimal.edn"
                                 "--step-paths" "test/fixtures/steps"
                                 "test/fixtures/features/simple.feature"]))]
      (is (= 0 code)))))
