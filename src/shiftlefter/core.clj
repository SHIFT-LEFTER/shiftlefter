(ns shiftlefter.core
  "Main CLI for ShiftLefter."
  (:require
   [babashka.fs :as fs]
   [clojure.main]
   [clojure.string :as str]
   [clojure.tools.cli :refer [parse-opts]]
   [shiftlefter.agent-doc :as agent-doc]
   [shiftlefter.costume :as costume]
   [shiftlefter.costume.custody :as custody]
   [shiftlefter.costume.names :as names]
   [shiftlefter.costume.wardrobe :as wardrobe]
   [shiftlefter.doctor :as doctor]
   [shiftlefter.gherkin.api :as api]
   [shiftlefter.gherkin.ddmin :as ddmin]
   [shiftlefter.gherkin.diagnostics :as diag]
   [shiftlefter.gherkin.fuzz :as fuzz]
   [shiftlefter.gherkin.io :as io]
   [shiftlefter.gherkin.verify :as verify]
   [shiftlefter.init :as init]
   [shiftlefter.orient :as orient]
   [shiftlefter.resolution :as resolution]
   [shiftlefter.project-context :as project-context]
   [shiftlefter.config :as config]
   [shiftlefter.runner.core :as runner]
   [shiftlefter.runner.tag-disposition :as tagd]
   [shiftlefter.stepengine.exec.abort :as abort]
   [shiftlefter.version :as version])
  (:gen-class))

;; -----------------------------------------------------------------------------
;; Path Resolution (WI-032.013)
;; -----------------------------------------------------------------------------
;; When sl is run from PATH, relative paths should resolve against the user's
;; working directory, not the project directory. The bin/sl script captures
;; the user's CWD in SL_USER_CWD before any cd operations.
;;
;; IMPORTANT FOR FUTURE PATH-BASED OPTIONS:
;; When adding new CLI options that take file/directory paths (e.g., glossaries,
;; interfaces, intent regions), use these helpers to resolve them:
;;
;;   (resolve-user-path path)      ; single path
;;   (resolve-user-paths paths)    ; multiple paths
;;
;; This ensures paths work correctly whether the user runs:
;;   - ./bin/sl from project root (relative to project)
;;   - sl from PATH in any directory (relative to user's CWD)
;;
;; See: run-cmd, fmt-cmd, ddmin-cmd for usage examples.
;;
;; `shiftlefter.paths/*user-cwd*` remains the daemon/request input seam. Command
;; path classes are resolved through `shiftlefter.project-context`.

(def cli-options
  [[nil "--check" "Check mode (verify without modifying)"]
   ["-w" "--write" "Format files in place"]
   [nil "--canonical" "Format to canonical style (stdout)"]
   [nil "--step-paths PATHS" "Step definition paths (comma-separated)"
    :parse-fn #(str/split % #",")]
   ["-c" "--config FILE" "Config file path (default: discovered sl/shiftlefter.edn)"]
   [nil "--tags TAGS" "Run only scenarios with any of these tags (comma-separated; repeatable; '@' optional; a bare key such as @env matches every @env=VALUE; naming @wip or @skip=REASON runs the scenarios that tag holds)"
    :parse-fn tagd/parse-tag-list
    :validate [tagd/valid-tag-set? "must be one or more non-empty tags without whitespace, '@' only at the start, a key before any '='"]
    :assoc-fn (fn [m k v] (update m k (fnil into #{}) v))]
   [nil "--skip-tags TAGS" "Skip scenarios with any of these tags (comma-separated; repeatable; exclude wins over --tags)"
    :parse-fn tagd/parse-tag-list
    :validate [tagd/valid-tag-set? "must be one or more non-empty tags without whitespace, '@' only at the start, a key before any '='"]
    :assoc-fn (fn [m k v] (update m k (fnil into #{}) v))]
   ;; -n: the make/rsync/git "show what would happen, do nothing" letter
   ;; (sl-mgmw, Chair-ruled 2026-10-20; -d would read as debug/daemon). A
   ;; typing convenience — docs and hints keep the long form.
   ["-n" "--dry-run" "Bind steps without executing (verify binding only)"]
   [nil "--skip-denials" "Run without the derived-denials matrix (sl/expectations.edn): no browser opens for it; every report says 'matrix skipped by filter' (per run; never a config key)"]
   [nil "--take-costume NAME" "Wear this costume although a person opened it (sl costume init/launch/the REPL); per run; repeatable"
    :parse-fn str/trim
    :validate [names/valid-costume-name? (str "must be a costume name (" names/costume-name-rule ")")]
    :assoc-fn (fn [m k v] (update m k (fnil conj #{}) (keyword v)))]
   [nil "--hold-unplannable" "Run what plans, hold the rest: scenarios with undefined, ambiguous or binding-error steps are deselected at planning and listed as held (per run; never a config key)"]
   [nil "--max-parallel N" "Run up to N scenarios concurrently (default 1; @serial and auto-serialized scenarios run alone)"
    :parse-fn #(Integer/parseInt %)
    :validate [pos-int? "must be a positive integer"]]
   [nil "--capture SPEC" "Capture policy: kind=policy pairs, comma-separated (e.g. screenshot=on-failure,console=every-step; policies: never|on-failure|every-step)"
    :parse-fn config/parse-capture-spec
    :validate [config/valid-capture-spec?
               "must be kind=policy pairs with policy one of never|on-failure|every-step"]]
   [nil "--step-delay D" "Pause D after each step that ran, for a person watching (e.g. 800ms, 2s; 0ms = off). Step durations leave it out; the run record says the run was paced"
    :parse-fn config/parse-step-delay
    :validate [some? "must be a duration like 800ms or 2s (a whole number with ms or s)"]]
   ["-s" "--seed SEED" "Random seed (run: the run seed — recorded and handed down, must be positive; fuzz: trial seed)"
    :parse-fn #(Long/parseLong %)]
   ["-t" "--trials N" "Number of fuzz trials"
    :parse-fn #(Integer/parseInt %)]
   ["-p" "--preset PRESET" "Fuzz preset (smoke/quick/nightly)"
    :parse-fn keyword]
   [nil "--save PATH" "Directory to save fuzz failures"
    :default "fuzz/artifacts"]
   [nil "--mutation" "Enable mutation fuzzing mode (FZ3)"]
   [nil "--sources SOURCES" "Mutation source: generated, corpus, or both"
    :default "generated"]
   [nil "--corpus-dir PATH" "Path to corpus directory"
    :default "compliance/gherkin/testdata/good"]
   [nil "--timeout-ms MS" "Per-parse timeout in milliseconds"
    :parse-fn #(Integer/parseInt %)
    :default 200]
   [nil "--combos N" "Number of combo mutations per source"
    :parse-fn #(Integer/parseInt %)
    :default 1]
   [nil "--strategy STRATEGY" "ddmin strategy: structured or raw-lines"
    :default "structured"]
   [nil "--budget-ms MS" "Global time budget for ddmin"
    :parse-fn #(Integer/parseInt %)
    :default 30000]
   [nil "--ci" "CI mode: run full test suite (kaocha, compliance, fuzz smoke)"]
   [nil "--fuzzed" "Check fuzz artifact integrity (slow with many artifacts)"]
   [nil "--edn" "Output in EDN format (machine-readable)"]
   [nil "--junit-xml PATH" "Write JUnit XML results to PATH (see ERRATA E009)"]
   [nil "--html PATH" "Write a self-contained HTML run report to PATH"]
   [nil "--list" "List available items for commands that support listing"]
   [nil "--no-color" "Disable ANSI color output"]
   [nil "--mode MODE" "ddmin mode: parse, pickles, lex, or auto"]
   [nil "--nrepl" "Start nREPL server (for IDE integration)"]
   [nil "--port PORT" "nREPL port (default: auto-select)"
    :parse-fn #(Integer/parseInt %)]
   [nil "--chrome-path PATH" "Explicit Chrome binary path (sl costume init/launch)"]
   [nil "--write-agents" "With `sl init`: append the agent on-ramp stanza to AGENTS.md (marker-guarded; sl-7dq5 F1 — never written without this explicit ask)"]
   [nil "--force" "Destroy a costume even if its browser is live (sl costume destroy)"]
   ;; sl-rju: low-profile, deliberately absent from --help. SL_NO_DAEMON is the
   ;; "don't daemon at all" escape, so this never needs a disable sentinel.
   [nil "--idle-timeout-min N" "Daemon idle timeout in minutes (default: 60)"
    :parse-fn #(Integer/parseInt %)]
   ;; sl-jima: counted — -v is level 1, -vv (or -v -v) level 2. No :default on
   ;; purpose: absent stays absent, so every truthiness read of :verbose is
   ;; untouched (a :default 0 would be truthy).
   ["-v" "--verbose" "Verbose output; -vv also shows each stepdef's pattern in the dry-run plan"
    :update-fn (fnil inc 0)]
   [nil "--version" "Print version"]
   ["-h" "--help"]])

(defn- normalize-cli-options [opts]
  (cond-> opts
    (:config opts) (assoc :config-path (:config opts))))

(defn- tag-filter-opt
  "Build the :tag-filter execute! opt from parsed --tags/--skip-tags sets,
   or nil when neither flag was given (sl-i608)."
  [opts]
  (when (or (seq (:tags opts)) (seq (:skip-tags opts)))
    (cond-> {}
      (seq (:tags opts)) (assoc :include (:tags opts))
      (seq (:skip-tags opts)) (assoc :exclude (:skip-tags opts)))))

(defn run-cmd
  "Run Gherkin scenarios.
   Arguments:
   - paths: space-separated paths/globs to feature files
   - opts: CLI options including :step-paths, :dry-run, :edn, :verbose

   Note: If --step-paths not specified, runner uses config or defaults to
   steps/ under the config root (sl/steps/). With no paths, the config
   feature corpus (default sl/features/) runs."
  ([paths opts]
   (run-cmd paths opts (project-context/resolve
                        (cond-> {}
                          (:config-path opts) (assoc :config-path (:config-path opts))))))
  ([paths opts project-context]
   (let [path-list (if (string? paths) [paths] paths)
         result (runner/execute! (cond-> {:paths path-list
                                          :project-context project-context
                                          :dry-run (:dry-run opts)
                                          :skip-denials (:skip-denials opts)
                                          :hold-unplannable (:hold-unplannable opts)
                                          :edn (:edn opts)
                                          :verbose (:verbose opts)
                                          :no-color (:no-color opts)}
                                   (:step-paths opts) (assoc :step-paths (:step-paths opts))
                                   (:junit-xml opts) (assoc :junit-xml (:junit-xml opts))
                                   (:html opts) (assoc :html (:html opts))
                                   (:max-parallel opts) (assoc :max-parallel (:max-parallel opts))
                                   (:take-costume opts) (assoc :take-costumes (:take-costume opts))
                                   (:seed opts) (assoc :seed (:seed opts))
                                   (:step-delay opts) (assoc :step-delay-ms (:step-delay opts))
                                   (:capture opts) (assoc :capture (:capture opts))
                                   (tag-filter-opt opts) (assoc :tag-filter (tag-filter-opt opts))
                                   (:config-path opts) (assoc :config-path (:config-path opts))
                                   ;; sl-8orx proof instrument (see dispatch).
                                   (:internal-crash-on opts) (assoc :internal-crash-on (:internal-crash-on opts))
                                   ;; sl-io05 proof instrument (see dispatch).
                                   (:internal-scenario-crash-on opts)
                                   (assoc :internal-scenario-crash-on (:internal-scenario-crash-on opts))))]
     (:exit-code result))))


(defn- print-parse-errors
  "Print parse errors in standard diagnostic format."
  [path errors]
  (diag/print-errors path errors))

(defn- print-io-error
  "Print I/O error in a consistent format."
  [result]
  (println "ERROR:" (:message result)))

;; --- Multi-file validation helpers ---

(defn- find-feature-files
  "Given a seq of paths, return all .feature files.
   Files are returned as-is, directories are globbed recursively."
  [paths]
  (mapcat
   (fn [path]
     (cond
       (fs/directory? path)
       (map str (fs/glob path "**.feature"))

       (and (fs/exists? path) (str/ends-with? (str path) ".feature"))
       [(str path)]

       (fs/exists? path)
       [] ;; exists but not a .feature file - skip silently

       :else
       nil)) ;; doesn't exist - will be handled as error
   paths))

(defn- check-single-file
  "Check if a single file is in canonical format.
   Returns {:path :status (:ok/:error/:not-found) :reason? :details?}"
  [path]
  (let [read-result (io/read-file-utf8 path)]
    (if (= :error (:status read-result))
      {:path path :status :not-found :message (:message read-result)}
      (let [result (api/fmt-check (:content read-result))]
        (case (:status result)
          :ok {:path path :status :ok}
          :comments {:path path
                     :status :comments
                     :comments (:comments result)}
          :error {:path path
                  :status :error
                  :reason (:reason result)
                  :details (:details result)
                  :message (:message result)})))))

(defn- path-exists?
  "Check if a path exists (file or directory)."
  [path]
  (fs/exists? path))

(defn- check-files
  "Check multiple paths for roundtrip validity.
   Returns {:results [...] :valid N :invalid N :not-found N :exit-code N}"
  [paths]
  (let [;; First check for non-existent paths
        missing (remove path-exists? paths)
        _ (when (seq missing)
            (doseq [p missing]
              (println (str "Checking " p "... NOT FOUND"))))

        ;; Find all .feature files from existing paths
        existing-paths (filter path-exists? paths)
        files (find-feature-files existing-paths)

        ;; Check each file
        results (mapv check-single-file files)

        ;; Categorize
        valid (count (filter #(= :ok (:status %)) results))
        invalid (count (filter #(= :error (:status %)) results))
        with-comments (count (filter #(= :comments (:status %)) results))
        not-found (+ (count missing)
                     (count (filter #(= :not-found (:status %)) results)))

        total (+ valid invalid with-comments)]
    {:results results
     :valid valid
     :invalid invalid
     :with-comments with-comments
     :not-found not-found
     :total total
     ;; Comment-bearing files do NOT fail the check (sl-q2uj): --write
     ;; refuses to reformat them, so a red check would be unfixable.
     :exit-code (cond
                  (seq missing) 2              ;; path doesn't exist
                  (zero? total) 2              ;; no .feature files found
                  (pos? invalid) 1             ;; one or more invalid
                  :else 0)}))                  ;; all valid

(defn- comment-lines-phrase
  "Human phrase for lost-comment maps: '3 comment lines (10, 15, 18)'."
  [comments]
  (let [n (count comments)]
    (str n " comment line" (when (not= 1 n) "s")
         " (" (str/join ", " (map :line comments)) ")")))

(defn- print-check-result
  "Print the result of checking a single file."
  [{:keys [path status reason details message comments]}]
  (case status
    :ok (println (str "Checking " path "... OK"))
    :not-found (println (str "Checking " path "... NOT FOUND"))
    :comments (do
                (println (str "Checking " path "... COMMENT-DROP GUARD"))
                (println (str "  canonical formatting would drop "
                              (comment-lines-phrase comments)
                              " — comment preservation is complete, so this is a"
                              " formatter bug, not your file; skipped, not counted"
                              " as a failure")))
    :error (do
             (println (str "Checking " path "... NEEDS FORMATTING"))
             (case reason
               :parse-errors (diag/print-errors-indented details)
               :needs-formatting nil  ;; message already says "NEEDS FORMATTING"
               (println (str "  " message))))))

(defn- print-check-summary
  "Print summary of check results."
  [{:keys [total valid invalid with-comments]}]
  (println)
  (println (str total " file" (when (not= 1 total) "s")
                " checked: " valid " valid, " invalid " invalid"
                (when (pos? with-comments)
                  (str ", " with-comments " skipped (comment-drop guard)")))))

;; --- In-place formatting helpers ---

(defn- format-single-file
  "Format a single file in place using canonical formatting.
   Returns {:path :status (:reformatted/:unchanged/:error/:not-found) :reason? :message?}"
  [path]
  (let [read-result (io/read-file-utf8 path)]
    (if (= :error (:status read-result))
      {:path path :status :not-found :message (:message read-result)}
      (let [original (:content read-result)
            result (api/fmt-canonical original)]
        (case (:status result)
          :ok
          (let [formatted (:output result)]
            (cond
              ;; Backstop (sl-q2uj guard, kept at sl-lg8v): canonical now
              ;; preserves comments, so this only fires on a printer
              ;; regression — refuse the write, leave the file untouched.
              (seq (:lost-comments result))
              {:path path
               :status :skipped-comments
               :comments (:lost-comments result)}

              (= original formatted)
              {:path path :status :unchanged}

              :else
              (do
                (spit path formatted)
                {:path path :status :reformatted})))

          :error
          {:path path
           :status :error
           :reason (:reason result)
           :message (:message result)
           :details (:details result)})))))

(defn- format-files
  "Format multiple paths in place.
   Returns {:results [...] :reformatted N :unchanged N :errors N :exit-code N}"
  [paths]
  (let [;; Check for non-existent paths
        missing (remove path-exists? paths)
        _ (when (seq missing)
            (doseq [p missing]
              (println (str "Formatting " p "... NOT FOUND"))))

        ;; Find all .feature files from existing paths
        existing-paths (filter path-exists? paths)
        files (find-feature-files existing-paths)

        ;; Format each file
        results (mapv format-single-file files)

        ;; Categorize
        reformatted (count (filter #(= :reformatted (:status %)) results))
        unchanged (count (filter #(= :unchanged (:status %)) results))
        skipped-comments (count (filter #(= :skipped-comments (:status %)) results))
        errors (count (filter #(= :error (:status %)) results))
        not-found (+ (count missing)
                     (count (filter #(= :not-found (:status %)) results)))

        total (+ reformatted unchanged skipped-comments errors)]
    {:results results
     :reformatted reformatted
     :unchanged unchanged
     :skipped-comments skipped-comments
     :errors errors
     :not-found not-found
     :total total
     ;; Refused comment-bearing files exit 0 (sl-q2uj): the skip is loud
     ;; but expected, so bulk `fmt --write` stays usable.
     :exit-code (cond
                  (seq missing) 2              ;; path doesn't exist
                  (zero? total) 2              ;; no .feature files found
                  (pos? errors) 1              ;; one or more had errors
                  :else 0)}))                  ;; all processed successfully

(defn- print-format-result
  "Print the result of formatting a single file."
  [{:keys [path status reason message details comments]}]
  (case status
    :reformatted (println (str "Formatting " path "... reformatted"))
    :unchanged (println (str "Formatting " path "... unchanged"))
    :not-found (println (str "Formatting " path "... NOT FOUND"))
    :skipped-comments
    (do
      (println (str "Formatting " path "... SKIPPED (comment-drop guard)"))
      (println (str "  refusing to reformat: canonical formatting would delete "
                    (comment-lines-phrase comments)
                    " — comment preservation is complete, so this is a"
                    " formatter bug, not your file"))
      (println "  file left untouched"))
    :error (do
             (println (str "Formatting " path "... ERROR"))
             (case reason
               :parse-errors (diag/print-errors-indented details)
               (println (str "  " message))))))

(defn- print-format-summary
  "Print summary of format results."
  [{:keys [total reformatted unchanged skipped-comments errors]}]
  (println)
  (println (str total " file" (when (not= 1 total) "s")
                " processed: " reformatted " reformatted, "
                unchanged " unchanged"
                (when (pos? skipped-comments)
                  (str ", " skipped-comments " skipped (comment-drop guard)"))
                (when (pos? errors) (str ", " errors " error" (when (not= 1 errors) "s"))))))

(defn- format-check-results-edn
  "Format check-files results as EDN."
  [{:keys [results valid invalid with-comments total exit-code]}]
  {:status (if (zero? invalid) :ok :fail)
   :files (mapv (fn [{:keys [path status reason details comments]}]
                  (cond-> {:path path :status status}
                    reason (assoc :reason reason)
                    (seq comments) (assoc :comments comments)
                    (seq details) (assoc :errors (mapv diag/format-error-edn details))))
                results)
   :summary {:total total :valid valid :invalid invalid :with-comments with-comments}
   :exit-code exit-code})

(defn- format-format-results-edn
  "Format format-files results as EDN."
  [{:keys [results reformatted unchanged skipped-comments errors total exit-code]}]
  {:status (if (zero? errors) :ok :fail)
   :files (mapv (fn [{:keys [path status reason details comments]}]
                  (cond-> {:path path :status status}
                    reason (assoc :reason reason)
                    (seq comments) (assoc :comments comments)
                    (seq details) (assoc :errors (mapv diag/format-error-edn details))))
                results)
   :summary {:total total :reformatted reformatted :unchanged unchanged
             :skipped-comments skipped-comments :errors errors}
   :exit-code exit-code})

(defn fmt-cmd
  "Format command: verify roundtrip fidelity or reformat.
   With --check: verify file(s) roundtrip without modification.
   With --write: format file(s) in place.
   With --canonical: format to canonical style and print to stdout.
   With --edn: output results in EDN format.
   Returns exit code 0 for success, 1 for failure, 2 for no files/path error."
  ([paths opts]
   (fmt-cmd paths opts (project-context/resolve
                        (cond-> {}
                          (:config-path opts) (assoc :config-path (:config-path opts))))))
  ([paths {:keys [check write canonical edn]} project-context]
  ;; Resolve paths against user's CWD (for running from PATH)
  (let [resolved-paths (project-context/resolve-cli-paths project-context paths)]
    (cond
      ;; --check mode: verify roundtrip via API
      check
      (if (empty? resolved-paths)
        (do (when-not edn
              (println "Error: No paths specified")
              (println "Usage: sl fmt --check <path> [<path2> ...]"))
            (when edn
              (println (pr-str {:status :error :reason :no-paths})))
            2)
        (let [{:keys [exit-code] :as summary} (check-files resolved-paths)]
          (if edn
            (println (pr-str (format-check-results-edn summary)))
            (do
              (doseq [r (:results summary)]
                (print-check-result r))
              (when (> (count (:results summary)) 1)
                (print-check-summary summary))))
          exit-code))

      ;; --write mode: format files in place
      write
      (if (empty? resolved-paths)
        (do (when-not edn
              (println "Error: No paths specified")
              (println "Usage: sl fmt --write <path> [<path2> ...]"))
            (when edn
              (println (pr-str {:status :error :reason :no-paths})))
            2)
        (let [{:keys [exit-code] :as summary} (format-files resolved-paths)]
          (if edn
            (println (pr-str (format-format-results-edn summary)))
            (do
              (doseq [r (:results summary)]
                (print-format-result r))
              (when (> (count (:results summary)) 1)
                (print-format-summary summary))))
          exit-code))

      ;; --canonical mode: format via API and print (single file only)
      canonical
      (let [path (first resolved-paths)]
        (when (and (> (count resolved-paths) 1) (not edn))
          (println "Warning: --canonical only processes first file"))
        (if (nil? path)
          (do (if edn
                (println (pr-str {:status :error :reason :no-path}))
                (do (println "Error: No path specified")
                    (println "Usage: sl fmt --canonical <path>")))
              2)
          (let [read-result (io/read-file-utf8 path)]
            (if (= :error (:status read-result))
              (do (if edn
                    (println (pr-str {:status :error :reason :io-error :message (:message read-result)}))
                    (print-io-error read-result))
                  1)
              (let [result (api/fmt-canonical (:content read-result))]
                (case (:status result)
                  :ok
                  (do
                    ;; stdout output is not destructive, but warn on stderr so
                    ;; piped `--canonical > file` flows can't lose comments
                    ;; silently (sl-q2uj).
                    (when-let [lost (seq (:lost-comments result))]
                      (binding [*out* *err*]
                        (println (str "WARNING: canonical output drops "
                                      (comment-lines-phrase lost)
                                      " — comment preservation is complete, so this"
                                      " is a formatter bug, not your file"))))
                    (if edn
                      (do (println (pr-str {:status :ok
                                            :output (:output result)}))
                          0)
                      (do (print (:output result)) (flush) 0)))

                  :error
                  (do (if edn
                        (println (pr-str {:status :error
                                          :reason (:reason result)
                                          :errors (mapv diag/format-error-edn (:details result))}))
                        (case (:reason result)
                          :parse-errors (print-parse-errors path (:details result))
                          (println "ERROR:" (:message result))))
                      1)))))))

      ;; No mode specified
      :else
      (do (println "Usage: sl fmt --check <path> [<path2> ...]   (verify roundtrip)")
          (println "       sl fmt --write <path> [<path2> ...]   (format in place)")
          (println "       sl fmt --canonical <path>             (format to stdout)")
          1)))))

(defn fuzz-cmd
  "Fuzz command: run randomized testing on parser.
   Returns exit code 0 for all pass, 1 for any failures."
  [{:keys [seed trials preset save verbose mutation sources corpus-dir timeout-ms combos]}]
  (if mutation
    ;; Mutation fuzzing mode (FZ3)
    (try
      (let [opts (cond-> {:verbose (boolean verbose)
                          :save save
                          :sources (keyword sources)
                          :corpus-dir corpus-dir
                          :timeout-ms timeout-ms
                          :combos combos}
                   seed (assoc :seed seed)
                   trials (assoc :trials trials)
                   preset (assoc :preset preset))
            result (fuzz/run-mutations opts)]
        (println)
        (println (format "Mutation fuzz complete: %d mutations (%d graceful, %d survived, %d timeout, %d exception)"
                         (:mutations/total result)
                         (:mutations/graceful result)
                         (:mutations/survived result)
                         (:mutations/timeout result)
                         (:mutations/exception result)))
        (println (format "  Unique signatures: %d, Artifacts saved: %d (seed=%d)"
                         (:signatures/unique result)
                         (:artifacts/saved result)
                         (:seed result)))
        (when (seq (:failures result))
          (println "Failures saved to:")
          (doseq [path (:failures result)]
            (println "  " path)))
        (if (= :ok (:status result)) 0 1))
      (catch clojure.lang.ExceptionInfo e
        (if (= :corpus-not-found (:reason (ex-data e)))
          (do
            (println "Error:" (ex-message e))
            2)
          (throw e))))

    ;; Valid generation mode (FZ1/FZ2)
    (let [opts (cond-> {:verbose (boolean verbose)
                        :save save}
                 seed (assoc :seed seed)
                 trials (assoc :trials trials)
                 preset (assoc :preset preset))
          result (fuzz/run opts)]
      (println)
      (println (str "Fuzz complete: " (:passed result) " passed, "
                    (:failed result) " failed"
                    " (seed=" (:seed result)
                    ", generator=" (:generator-version result) ")"))
      (when (seq (:failures result))
        (println "Failures saved to:")
        (doseq [path (:failures result)]
          (println "  " path)))
      (if (= :ok (:status result)) 0 1))))

(defn ddmin-cmd
  "Delta-debugging minimizer command.
   Returns exit code 0 for success, 1 for failure."
  ([path opts]
   (ddmin-cmd path opts (project-context/resolve
                         (cond-> {}
                           (:config-path opts) (assoc :config-path (:config-path opts))))))
  ([path {:keys [mode strategy timeout-ms budget-ms verbose]} project-context]
  ;; Resolve path against user's CWD (for running from PATH)
  (let [resolved-path (project-context/resolve-cli-path project-context path)
        ;; Check if path is a file or artifact directory
        is-artifact-dir? (and (fs/directory? resolved-path)
                              (fs/exists? (fs/path resolved-path "case.feature"))
                              (fs/exists? (fs/path resolved-path "result.edn")))

        ;; Build opts, filtering out nil values to let ddmin use defaults
        opts (cond-> {}
               mode (assoc :mode (keyword mode))
               strategy (assoc :strategy (keyword strategy))
               timeout-ms (assoc :timeout-ms timeout-ms)
               budget-ms (assoc :budget-ms budget-ms))]

    (try
      (if is-artifact-dir?
        ;; Run on fuzz artifact
        (let [result (ddmin/ddmin-artifact resolved-path opts)]
          (println (format "Minimized %s" resolved-path))
          (println (format "  Original: %d bytes -> Minimized: %d bytes (%.0f%% reduction)"
                           (count (:original result))
                           (count (:minimized result))
                           (* 100 (- 1 (:reduction-ratio result)))))
          (println (format "  Steps: %d, Removed: %d %s"
                           (:steps result)
                           (:removed result)
                           (if (= (:strategy result) :raw-lines) "lines" "units")))
          (println (format "  Output: %s" (:min-file result)))
          (if (:signatures-match? result) 0 1))

        ;; Run on single file
        (let [content (io/slurp-utf8 resolved-path)
              result (ddmin/ddmin content opts)]
          (if (= :no-failure (:reason (:baseline-sig result)))
            (do
              (println (format "Error: %s does not produce a failure" resolved-path))
              1)
            (do
              (println (format "Minimized %s" resolved-path))
              (println (format "  Original: %d bytes -> Minimized: %d bytes (%.0f%% reduction)"
                               (count (:original result))
                               (count (:minimized result))
                               (* 100 (- 1 (:reduction-ratio result)))))
              (println (format "  Steps: %d, Removed: %d %s"
                               (:steps result)
                               (:removed result)
                               (if (= (:strategy result) :raw-lines) "lines" "units")))
              (println (format "  Mode: %s, Strategy: %s"
                               (name (:mode result))
                               (name (:strategy result))))
              (when verbose
                (println)
                (println "Minimized content:")
                (println (:minimized result)))
              ;; Write output
              (let [out-path (str resolved-path ".min")]
                (spit out-path (:minimized result))
                (println (format "  Output: %s" out-path)))
              (if (:signatures-match? result) 0 1)))))

      (catch clojure.lang.ExceptionInfo e
        (println (format "Error: %s" (ex-message e)))
        1)

      (catch Exception e
        (println (format "Error: %s" (.getMessage e)))
        1)))))

(defn verify-cmd
  "Verify command: run validator and optionally CI checks.
   Returns exit code 0 for success, 1 for failures, 2 for verify errors or
   :skip (not in the framework repo — verify is a framework-dev tool; the
   un-runnable-invocation code, so scripting `sl verify` into a consumer
   project's CI can never pass silently, sl-5b18). In human mode the skip
   notice goes to stderr; --edn keeps the EDN result on stdout either way."
  [{:keys [ci fuzzed edn]}]
  (try
    (let [result (verify/run-checks {:ci ci :fuzzed fuzzed})]
      (if edn
        (println (verify/format-edn result))
        (if (= :skip (:status result))
          (binding [*out* *err*]
            (println (:message result)))
          (verify/print-human result)))
      (case (:status result)
        :ok 0
        :skip 2
        :fail 1))
    (catch Exception e
      (if edn
        (println (pr-str {:status :error :message (.getMessage e)}))
        (println (str "Verify error: " (.getMessage e))))
      2)))

;; -----------------------------------------------------------------------------
;; Costume Command (sl-rnm)
;; -----------------------------------------------------------------------------
;; Costumes are persistent, authenticated browser profiles. `init` launches the
;; costume's plain Chrome and leaves it open for a one-time human login; `close`
;; shuts it down cleanly; the profile then persists so `sl run` can wear it via
;; a subject's :wears binding ("bring your own authenticated session"). A run
;; refuses a costume still open by hand unless told --take-costume NAME
;; (sl-3j7c). No flags, no anti-detection.

(defn- print-costume-error!
  "Print a costume command's structured error to stderr."
  [result]
  (binding [*out* *err*]
    (println (or (get-in result [:error :message]) "Costume command failed"))))

(def ^:private costume-usage
  (str "Usage: sl costume init <name> [--chrome-path PATH]\n"
       "       sl costume launch <name> [--chrome-path PATH]\n"
       "       sl costume hand-over <name>\n"
       "       sl costume close <name>\n"
       "       sl costume list\n"
       "       sl costume destroy <name> [--force]"))

(defn- costume-init-cmd
  [name-str {:keys [chrome-path]}]
  (if name-str
    (let [opts   (cond-> {:opened-via "sl costume init"} chrome-path (assoc :chrome-path chrome-path))
          result (costume/init-costume! (keyword name-str) opts)]
      (if (:error result)
        (do (print-costume-error! result) 1)
        (let [costume (:costume result)]
          (println (format "Costume :%s launched on port %d (pid %d) -- log in, then `sl costume hand-over %s`."
                           (name costume) (:port result) (:pid result) (name costume)))
          (println "  A run will not wear it while it is open by hand; once handed over, it stays open and logged in for runs.")
          (println (format "  wardrobe: %s" (str (fs/absolutize (wardrobe/costume-dir costume)))))
          0)))
    (do (println "Usage: sl costume init <name> [--chrome-path PATH]") 2)))

(defn- costume-launch-cmd
  "Open an existing costume's Chrome for a person, nothing attached
   (sl-2de7's relaunch, renamed by sl-3j7c)."
  [name-str {:keys [chrome-path]}]
  (if name-str
    (let [opts   (cond-> {:opened-via "sl costume launch"} chrome-path (assoc :chrome-path chrome-path))
          result (costume/launch-costume! (keyword name-str) opts)]
      (if (:error result)
        (do (print-costume-error! result) 1)
        (do (println (if (= :already-running (:status result))
                       (format "Costume :%s already running on port %d (pid %d)."
                               name-str (:port result) (:pid result))
                       (format "Costume :%s launched on port %d (pid %d) -- log in, then `sl costume hand-over %s`."
                               name-str (:port result) (:pid result) name-str)))
            0)))
    (do (println "Usage: sl costume launch <name> [--chrome-path PATH]") 2)))

(defn- costume-close-cmd
  "Shut a costume's Chrome down cleanly (sl-3j7c): its cookies are written
   to disk; a session cookie does not survive."
  [name-str]
  (if name-str
    (let [result (costume/close-costume! (keyword name-str))]
      (if (:error result)
        (do (print-costume-error! result) 1)
        (do (println (if (= :not-running (:status result))
                       (format "Costume :%s is not running." name-str)
                       (format "Costume :%s closed (pid %d)." name-str (:pid result))))
            0)))
    (do (println "Usage: sl costume close <name>") 2)))

(defn- costume-hand-over-cmd
  "Hand a costume a person opened over to runs (Chair ruling 2026-11-19):
   it stays open and logged in; a run wears it without --take-costume."
  [name-str]
  (if name-str
    (let [result (costume/hand-over-costume! (keyword name-str) {:via "sl costume hand-over"})]
      (if (:error result)
        (do (print-costume-error! result) 1)
        (do (println (format "Costume :%s handed over (pid %d): it stays open and logged in, and a run wears it."
                             name-str (:pid result)))
            0)))
    (do (println "Usage: sl costume hand-over <name>") 2)))

(defn- costume-list-cmd
  []
  (let [costumes (costume/list-costumes)
        ;; One clock read for the whole listing — ages are relative to the
        ;; same instant.
        now (java.time.Instant/now)]
    (if (empty? costumes)
      (println "No costumes. Create one with: sl costume init <name>")
      (doseq [c costumes]
        ;; sl-cdrg (F8 posture 1): staleness made visible. "connected" is
        ;; exactly what the datum means — the last init/connect/reconnect
        ;; stamp, not last use.
        (println (format "  %-16s %-8s port %-6s pid %-8s connected %s"
                         (str (:name c)) (name (:status c))
                         (or (:port c) "-") (or (:pid c) "-")
                         (if-let [age (costume/age-label
                                       (get-in c [:meta :last-connected-at]) now)]
                           (str age " ago")
                           "-")))
        ;; sl-3j7c: custody — who opened the running browser, who wears it.
        (when-let [o (:open-for c)]
          (println (str "  " (format "%-16s" "") " opened " (custody/describe-opener o))))
        (when-let [w (:worn-by c)]
          (println (str "  " (format "%-16s" "") " worn by " (custody/describe-lock w))))
        ;; sl-5fn5: the OS gave the costume's port to another process.
        (when-let [{:keys [port pid]} (:port-held-by c)]
          (println (str "  " (format "%-16s" "") " port " port " is held by pid " pid
                        " (not this costume's browser)")))))
    ;; sl-a8j1: folders no verb can name are counted, never listed as costumes.
    (when-let [odd (seq (wardrobe/not-costume-folders))]
      (binding [*out* *err*]
        (println (str "  " (count odd) (if (= 1 (count odd)) " folder" " folders")
                      " in the wardrobe not named as a costume, which no costume command acts on: "
                      (str/join ", " (map pr-str odd))))))
    0))

(defn- costume-destroy-cmd
  [name-str {:keys [force]}]
  (if name-str
    (let [result (costume/destroy-costume! (keyword name-str)
                                           {:force (boolean force)})]
      (if (:error result)
        (do (print-costume-error! result)
            ;; Refusals are overridable — surface the exact rerun (sl-7q7w).
            (when (#{:costume/browser-live :costume/meta-unreadable}
                   (get-in result [:error :type]))
              (binding [*out* *err*]
                (println (format "  rerun with: sl costume destroy %s --force" name-str))))
            1)
        (do (println (format "Costume :%s destroyed." name-str))
            (when-let [{:keys [port pid]} (:port-held-by result)]
              (println (format "  Port %d is held by pid %d, not this costume's browser; it was left alone."
                               port pid)))
            0)))
    (do (println "Usage: sl costume destroy <name> [--force]") 2)))

(defn costume-cmd
  "Manage costumes (sl-rnm). Dispatches on the subcommand (second arguments).
   Returns exit code 0 on success, 1 on error, 2 on usage (un-runnable
   invocation, sl-7c7i)."
  ([arguments options]
   (costume-cmd arguments options (project-context/resolve
                                   (cond-> {}
                                     (:config-path options) (assoc :config-path (:config-path options))))))
  ([arguments options project-context]
   (binding [wardrobe/*project-context* project-context]
     (let [name-str (nth arguments 2 nil)
           verb (second arguments)]
       ;; sl-a8j1: every verb that takes a name checks it before any path
       ;; or keyword is made of it — "" was the wardrobe, ".." its parent,
       ;; and (keyword "a/b") is namespace a, name b. Un-runnable: exit 2.
       (if (and name-str
                (#{"init" "launch" "hand-over" "close" "destroy"} verb)
                (not (names/valid-costume-name? name-str)))
         (do (binding [*out* *err*]
               (println (names/invalid-name-message name-str)))
             2)
         (case verb
           "init"     (costume-init-cmd name-str options)
           "launch"   (costume-launch-cmd name-str options)
           "hand-over" (costume-hand-over-cmd name-str)
           "close"    (costume-close-cmd name-str)
           "list"     (costume-list-cmd)
           "destroy"  (costume-destroy-cmd name-str options)
           (do (println costume-usage) 2)))))))

;; -----------------------------------------------------------------------------
;; Daemon Command (sl-rju)
;; -----------------------------------------------------------------------------

(defn daemon-cmd
  "Warm-execution-path daemon controls (sl-rju). `serve` starts the long-lived
   JVM and BLOCKS until idle-reaped or stopped. `status`/`stop` are the wrapper's
   job (bin/sl, sl-x6r), not wired here.

   Runtime-requires shiftlefter.daemon (same lazy pattern as repl-cmd's nREPL
   require) so the cold path never loads the daemon ns. Returns an exit code."
  ([arguments options]
   (daemon-cmd arguments options (project-context/resolve
                                  (cond-> {}
                                    (:config-path options) (assoc :config-path (:config-path options))))))
  ([arguments options project-context]
  (case (second arguments)
    "serve" (do
              (require 'shiftlefter.daemon)
              ;; Anchor via instance-root, NOT :project-root — the two differ in
              ;; the no-config case (:defaults ⇒ cwd), where the wrapper waits at
              ;; the git toplevel instead. The rules must agree or every call
              ;; stalls cold and the daemon leaks unreachable (sl-v7l6).
              (let [root (project-context/instance-root project-context)]
                ((resolve 'shiftlefter.daemon/serve!)
                 (cond-> {}
                   root (assoc :root root)
                   (:idle-timeout-min options) (assoc :idle-timeout-min (:idle-timeout-min options))))))
    (do (binding [*out* *err*]
          (println "Usage: sl daemon serve [--idle-timeout-min N]"))
        2))))

;; -----------------------------------------------------------------------------
;; REPL Command (WI-033.017)
;; -----------------------------------------------------------------------------

(defn repl-cmd
  "Start an interactive REPL or nREPL server with ShiftLefter loaded.

   Modes:
   - Interactive (default): launches clojure.main/repl with ShiftLefter available
   - nREPL (--nrepl): starts nREPL server with CIDER middleware for IDE integration

   In nREPL mode, writes .nrepl-port file and blocks until interrupted.
   In interactive mode, runs until the user exits (Ctrl-D or (exit))."
  [{:keys [nrepl port]}]
  (if nrepl
    ;; nREPL server mode
    (let [nrepl-port (or port 0)]
      (require 'nrepl.server 'cider.nrepl)
      (let [start-server (resolve 'nrepl.server/start-server)
            default-handler (resolve 'nrepl.server/default-handler)
            ;; cider-middleware is a vector of SYMBOLS — nREPL 1.7's
            ;; default-handler requires resolved middleware vars
            cider-mw-vec @(resolve 'cider.nrepl/cider-middleware)
            handler (apply default-handler (map requiring-resolve cider-mw-vec))
            server (start-server :port nrepl-port :handler handler)
            actual-port (:port server)
            port-file (java.io.File. ".nrepl-port")]
        (spit port-file (str actual-port))
        (.deleteOnExit port-file)
        (println (str "nREPL server started on port " actual-port))
        (println "  .nrepl-port file written")
        (println)
        (println "Connect your IDE to this port, then try:")
        (println "  (require '[shiftlefter.repl :refer :all])")
        ;; Block until interrupted
        (try
          @(promise)
          (catch Exception _
            (.delete port-file)))))
    ;; Interactive REPL mode
    (do
      (println "ShiftLefter REPL")
      (println "Try: (require '[shiftlefter.repl :refer :all])")
      (println)
      (clojure.main/repl
       :init (fn []
               (in-ns 'user)
               (refer-clojure))))))

(defn dispatch
  "Run one CLI command and RETURN its exit code (0/1/2/3/4 — the verdict
   contract, shiftlefter.runner.verdict) without touching the JVM. Returns
   the sentinel `:repl` for the repl branch, which blocks and has no exit
   code — `-main` handles that.

   This is the single command-dispatch entry point shared by the cold CLI
   (`-main`) and the warm daemon (sl-rju). No branch here calls `System/exit`;
   the daemon serializes calls in one long-lived JVM, so exiting must stay in
   `-main`."
  [args]
  ;; Internal test hook (sl-7wv): deliberately throw so the standing warm-path
  ;; suite can assert crash->exit-3 parity across a real process boundary (cold
  ;; -main and warm dispatch! both catch Throwable -> 3). Checked on raw args
  ;; before parse-opts, which would otherwise reject it as an unknown option.
  ;; Undocumented in --help; mirrors the --sl-internal-stop convention.
  (when (some #{"--sl-internal-crash"} args)
    (throw (ex-info "sl-internal-crash: deliberate crash for exit-3 parity testing (sl-7wv)" {})))
  ;; sl-8orx: the `=SUBSTRING` form crashes the COORDINATOR mid-group instead
  ;; — a probe reporter throws when the named scenario's envelope completes
  ;; (runner/core crash-probe-reporter) — so the crash-marker seam is
  ;; reachable from a cold `sl run`. Same convention: raw args, undocumented.
  (let [crash-prefix "--sl-internal-crash="
        crash-on (some #(when (str/starts-with? % crash-prefix)
                          (subs % (count crash-prefix)))
                       args)
        args (if crash-on
               (vec (remove #(str/starts-with? % crash-prefix) args))
               args)
        ;; sl-io05: the sibling form crashes INSIDE the per-scenario weave —
        ;; a throw escaping execute-scenario-with-cleanup for the named
        ;; scenario (stepengine/exec/cleanup) — so the runner-crash route is
        ;; reachable on every scheduler path (--max-parallel 1, a pool task,
        ;; the @serial tail). Same convention: raw args, undocumented.
        scenario-crash-prefix "--sl-internal-scenario-crash="
        scenario-crash-on (some #(when (str/starts-with? % scenario-crash-prefix)
                                   (subs % (count scenario-crash-prefix)))
                                args)
        args (if scenario-crash-on
               (vec (remove #(str/starts-with? % scenario-crash-prefix) args))
               args)
        parsed (parse-opts args cli-options)
        options (cond-> (normalize-cli-options (:options parsed))
                  crash-on (assoc :internal-crash-on crash-on)
                  scenario-crash-on (assoc :internal-scenario-crash-on scenario-crash-on))
        arguments (:arguments parsed)
        errors (:errors parsed)
        needs-project-context? (not (or (seq errors)
                                        (:help options)
                                        (:version options)
                                        (= (first arguments) "agent-doc")))
        project-context (when needs-project-context?
                          (project-context/resolve
                           (cond-> {}
                             (:config-path options) (assoc :config-path (:config-path options)))))]
    (cond
      ;; Arg-parse errors are un-runnable invocations → exit 2, like the
      ;; unknown-command branch (sl-7c7i, Chair-ratified 08-09: exit 1 is
      ;; reserved for 'a scenario failed'; a typo'd flag never executed
      ;; anything).
      (seq errors)
      (do
        (binding [*out* *err*]
          (doseq [e errors] (println e))
          (println "\nUse --help for usage."))
        2)

      ;; NOTE (sl-a7sx, Warden W23 — Chair ruling 09-03 REVERSING sl-7dq5
      ;; F8): --dry-run with --html/--junit-xml is no longer refused here.
      ;; The refusal guarded only the CLI flags; the config mirror
      ;; [:runner :report …] — which `sl init` scaffolds — bypassed it and
      ;; reproduced the exact silent-no-file defect. Flag and config now
      ;; behave the SAME: the dry run proceeds, exit 0, and the runner
      ;; prints one stderr line naming what was not written (plus the
      ;; additive :run/reports-not-written key under --edn). See
      ;; runner.core/dry-run-reports-not-written.

      (:help options)
      (do
        (println "Usage:
  sl run <path> [<path2> ...] [--step-paths p1,p2] [-c FILE|--config FILE] [--tags t1,t2] [--skip-tags t1,t2] [--max-parallel N] [--seed N] [--capture k=v,...] [--step-delay D] [-n|--dry-run] [--skip-denials] [--take-costume NAME] [--hold-unplannable] [--edn] [--junit-xml PATH] [--html PATH] [-v]
        (--hold-unplannable runs what plans and holds the rest: scenarios with undefined, ambiguous or binding-error steps are deselected at planning and listed as held; per run, never a config key)
        (--junit-xml writes a CI-ingestible report; no file on planning error — see ERRATA E009; under --dry-run: noticed on stderr, not written)
        (--html writes a self-contained HTML run report; open it in any browser, no server needed; under --dry-run: noticed on stderr, not written)
        (--max-parallel N runs up to N scenarios concurrently; @serial-tagged and auto-serialized scenarios run alone)
        (--capture kind=policy,... captures artifacts into the run's results dir; kinds screenshot/console/page-source, policies never/on-failure/every-step)
        (--step-delay D pauses D (e.g. 800ms, 2s) after each step that ran, so a person can follow a demo; step durations leave it out and the run record says it was paced)
  sl fmt --check <path> [<path2> ...]   (validate files/directories)
  sl fmt --write <path> [<path2> ...]   (format in place)
  sl fmt --canonical <path>             (format to stdout)
  sl repl [--nrepl] [--port PORT] [--clj]   (interactive REPL or nREPL server; --clj merges your deps.edn)
  sl agent-doc [topic]                  (print packaged agent doctrine)
  sl agent-doc --list                   (list packaged agent doctrine topics)
  sl orient [--edn] [-c FILE]           (project orientation; --edn dumps the full projection)
  sl glossary [subjects|verbs|objects|duplicates] [path ...] [--tags T] [--skip-tags T] [--edn] [-c FILE]
                                        (resolved vocabulary: provenance + corpus usage markers; duplicates = locator collisions)
  sl explain <name|'{locator}'> [path ...] [--tags T] [--edn] [-c FILE]
                                        (resolve one name: kind, def site, frames, bindings incl. missing, corpus usage; a {..} arg reverse-looks-up its owning intents)
  sl gherkin fuzz [--preset smoke|quick|nightly] [--seed N] [--trials N] [-v]
  sl gherkin fuzz --mutation [--sources generated|corpus|both] [--timeout-ms N]
  sl gherkin ddmin <path> [--mode parse|pickles|lex|auto] [--strategy structured|raw-lines]
  sl verify [--ci] [--fuzzed] [--edn]   (validator checks, optionally full CI; framework-dev tool — exits 2 outside the framework repo)
  sl costume init <name> [--chrome-path PATH]   (launch a costume for one-time login)
  sl costume launch <name> [--chrome-path PATH] (open a costume's Chrome for a person, nothing attached)
  sl costume hand-over <name>                   (give a costume a person opened to runs; it stays open and logged in)
  sl costume close <name>                       (shut a costume's Chrome down cleanly; its cookies are kept)
  sl costume list                               (list costumes + status)
  sl costume destroy <name> [--force]           (remove a costume; refuses while its browser is live)
  sl doctor [--list] [--edn]            (machine pre-flight probes; --list shows exactly what is and isn't checked)
  sl daemon serve [--idle-timeout-min N]        (start the warm-path daemon; normally auto-spawned)
  sl daemon status                              (show this project's daemon)
  sl daemon stop                                (stop this project's daemon)
  sl daemon abort                               (abort the run in flight; the daemon survives)
  sl --version                                  (print version)")
        0)

      (:version options)
      (do
        (println (version/version))
        0)

      ;; sl-kp3v (Warden B06): -n/--dry-run is parsed globally but only
      ;; `run` has a dry run. Accepted and ignored, it meant "do it":
      ;; `sl costume destroy NAME --force -n` destroyed. Refused before any
      ;; command code runs; cold and warm both come through here.
      (and (:dry-run options) (not= "run" (first arguments)))
      (do
        (binding [*out* *err*]
          (println (str "-n/--dry-run is a dry run of `sl run` only; `sl "
                        (str/join " " (take 2 (remove #(str/starts-with? % "-") arguments)))
                        "` has none, so nothing was done")))
        2)

      (= (first arguments) "run")
      (run-cmd (rest arguments) options project-context)

      (= (first arguments) "fmt")
      (fmt-cmd (rest arguments) options project-context)

      (and (= (first arguments) "gherkin")
           (= (second arguments) "fuzz"))
      (fuzz-cmd options)

      (and (= (first arguments) "gherkin")
           (= (second arguments) "ddmin"))
      (let [path (nth arguments 2 nil)]
        (if path
          (ddmin-cmd path options project-context)
          (do
            (println "Usage: sl gherkin ddmin <path>")
            2)))

      (= (first arguments) "verify")
      (verify-cmd options)

      (= (first arguments) "agent-doc")
      (agent-doc/agent-doc-cmd arguments options)

      (= (first arguments) "orient")
      (orient/orient-cmd arguments options project-context)

      (= (first arguments) "glossary")
      (resolution/glossary-cmd arguments options project-context)

      (= (first arguments) "explain")
      (resolution/explain-cmd arguments options project-context)

      (= (first arguments) "costume")
      (costume-cmd arguments options project-context)

      (= (first arguments) "doctor")
      (doctor/doctor-cmd (rest arguments) options project-context)

      ;; Low-profile scaffold entrypoint (sl-sl-init-scaffold-cn7): invoked by
      ;; release/install.sh in the breath that creates sl/; deliberately
      ;; absent from --help until system-wide distribution (sl-f1ir).
      (= (first arguments) "init")
      (init/init-cmd options)

      (= (first arguments) "daemon")
      (daemon-cmd arguments options project-context)

      (= (first arguments) "repl")
      :repl

      :else
      ;; Unknown command: usage/CLI error (sl-von). Hint → stderr (stdout stays
      ;; clean for machine consumers, matching orient/agent-doc discipline);
      ;; exit 2 per the verdict contract (shiftlefter.runner.verdict: 0=pass
      ;; 1=fail 2=planning 3=crash 4=degraded — the un-runnable-invocation
      ;; code, as used for repl-rejection and ambiguous config). Was exit 0 +
      ;; stdout (pre-de-exit parity). Warm parity is automatic:
      ;; daemon/dispatch! delegates unknown commands here.
      (do
        (binding [*out* *err*]
          (println "Unknown command. Use --help"))
        2))))

(defn handle-cold-sigint!
  "The cold-path SIGINT handler body (sl-617t) — one call per keypress,
   on the JVM's signal-dispatch thread. Two strikes:

   - no run registered (Ctrl-C before execution began, or a non-run
     command): the JVM's own interrupted status, exit 130 — nothing ran,
     nothing to report; outside the verdict table by design.
   - strike one: request the abort and print the immediate line, then
     RETURN — the run winds down at its next step boundary through the
     normal epilogue (Afters, cleanup, :stop, reports) and -main exits 4.
   - strike two: the crash row — 'you accepted the mess and the report
     says so': the registered crash epilogue (8orx markers, the EDN crash
     form, the 'Runner crash:' line) then exit 3, from this thread, at
     once. Unless the run is already finalizing (the final report writes
     have begun — Tower fold-in C1 / fit-pass P1): then the strike is a
     NO-OP with a line — never exit 3, the epilogue finishes and -main
     exits 4; a crash marker written now would race the very writers
     that are producing the truthful artifacts.
   - later strikes: ignored — the exit is in progress.

   `exit!` is injectable for tests (default `System/exit`)."
  ([] (handle-cold-sigint! #(System/exit %)))
  ([exit!]
   (let [{:keys [outcome] :as r} (abort/cold-sigint!)]
     (case outcome
       :no-run (exit! 130)
       :aborting (binding [*out* *err*]
                   (println (abort/announce-line r))
                   (flush))
       :crash (if (:finalizing? r)
                (binding [*out* *err*]
                  (println "second interrupt: final reports being written; exiting 4")
                  (flush))
                (do (binding [*out* *err*]
                      (println "second interrupt: abandoning the unwind — crash row; exit 3")
                      (flush))
                    (when-let [epilogue (:crash-epilogue r)]
                      (try
                        (epilogue (ex-info "run abandoned: second interrupt during the abort unwind"
                                           {:type :runner/abort-abandoned}))
                        (catch Throwable t
                          (binding [*out* *err*]
                            (println (str "Crash epilogue failed: "
                                          (.getName (class t)) ": " (ex-message t)))))))
                    (exit! 3)))
       nil))))

(defn- install-cold-sigint-handler!
  "Replace the JVM's default SIGINT action (exit 130) with the abort trap
   (sl-617t) — cold path only. `daemon serve` skips it (the daemon JVM is
   spawned SIGINT-ignored by the wrapper, and the warm client is the one
   that traps Ctrl-C); an already-ignored or VM-owned signal throws
   IllegalArgumentException, which is tolerated: the default stays."
  [args]
  (when-not (and (= "daemon" (first args)) (= "serve" (second args)))
    (try
      (sun.misc.Signal/handle
       (sun.misc.Signal. "INT")
       (reify sun.misc.SignalHandler
         (handle [_ _sig] (handle-cold-sigint!))))
      (catch IllegalArgumentException _ nil))))

(defn -main [& args]
  ;; Crash parity (sl-rju): an uncaught Throwable becomes exit 3, the
  ;; "crash" code — matching shiftlefter.daemon/dispatch!'s contract so cold
  ;; and warm agree on every exit code (0/1/2/3/4). The catch wraps only `dispatch`;
  ;; the :repl branch must stay outside it (repl-cmd blocks and owns the process).
  (install-cold-sigint-handler! args)
  (let [result (try
                 (dispatch args)
                 (catch Throwable t
                   (.printStackTrace t)
                   3))]
    (if (= :repl result)
      ;; repl-cmd blocks (interactive REPL / nREPL server) and never returns an
      ;; exit code; let it own the process, exiting naturally (0) when done.
      (repl-cmd (:options (parse-opts args cli-options)))
      (System/exit result))))

;;(defn run [& args]
  ;;(apply -main args))
