(ns shiftlefter.costume.custody
  "Who opened a costume's Chrome, whether the browser on its port really is
   that costume's, and the cross-process lock on wearing it (sl-3j7c,
   slice 3).

   A costume's Chrome outlives the JVM that launched it — `sl costume init`
   and `sl costume launch` exit and leave it running for a person to log in;
   a run that relaunches a dead costume leaves it running after the run. So
   a later run cannot tell from \"it is running\" whether a person may still
   be using it. Nothing in Chrome reports a person, and an attach is
   invisible to them, so the rule is CUSTODY, not detection: the costume's
   meta records who opened its Chrome (`:open-for`), with the browser's pid
   and process start time, and a run refuses a costume opened by hand
   unless told `--take-costume NAME`.

   ## Identity

   `browser-identity` asks who listens on the costume's debug port and
   reads that process's command line (`ps` first — ProcessHandle often
   returns no arguments for another process on macOS — then ProcessHandle).
   The browser is this costume's only when that command line names this
   costume's profile folder. A stranger on the port (a developer's own
   Chrome, anything else) is never worn and never closed.

   ## Custody

   `opened-by` trusts the recorded `:open-for` only while the port's owner
   is the recorded pid with the recorded start time. A browser on the
   costume's profile that the records do not describe was opened outside
   ShiftLefter's records, and counts as opened by hand.

   ## The worn-by lock

   One wearer at a time ACROSS PROCESSES (the per-scenario guard, sl-s7t,
   covers one run only, and Chrome refuses no second wearer — measured).
   `acquire!` creates `worn-by.edn` in the costume folder atomically (a hard
   link to a fully written temp file: it fails if the lock exists, and a
   reader never sees a half-written one). The lock holds the run id, the
   run's pid and that process's start time. A lock whose owner is dead —
   the pid is gone, or alive with another start time, or it is THIS JVM
   with a run id this JVM is not running — is taken over with one notice
   line. A run's locks are released at its end (`end-run!`, from the
   runner's finally). The REPL takes no lock; it refuses while a live run
   holds one (a stated bound)."
  (:require [babashka.fs :as fs]
            [clojure.edn :as edn]
            [clojure.java.shell :as shell]
            [clojure.string :as str]
            [shiftlefter.browser.chrome :as chrome]
            [shiftlefter.costume.wardrobe :as wardrobe])
  (:import [java.nio.file FileAlreadyExistsException Files]
           [java.time Instant]))

;; -----------------------------------------------------------------------------
;; Process facts
;; -----------------------------------------------------------------------------

(defn- handle-of ^java.lang.ProcessHandle [pid]
  (when pid
    (let [h (java.lang.ProcessHandle/of (long pid))]
      (when (.isPresent h) (.get h)))))

(defn process-started-at
  "The process's start time as an ISO-8601 string, or nil when the process
   is gone or the time is not readable. Redefinable seam for tests."
  [pid]
  (when-let [h (handle-of pid)]
    (some-> (.orElse (.startInstant (.info h)) nil) str)))

(defn process-alive?
  "Whether `pid` names a live process. Redefinable seam for tests."
  [pid]
  (boolean (some-> (handle-of pid) .isAlive)))

(defn ps-command-line
  "`ps -ww -o args= -p pid`: the main path (sl-3j7c P4 — on macOS
   ProcessHandle often returns no arguments for a process this JVM did not
   start). nil when ps fails or prints nothing."
  [pid]
  (try
    (let [{:keys [exit out]} (shell/sh "ps" "-ww" "-o" "args=" "-p" (str pid))]
      (when (zero? exit) (not-empty (str/trim out))))
    (catch Exception _ nil)))

(defn handle-command-line
  "ProcessHandle's command line, the fallback. nil when not readable."
  [pid]
  (when-let [h (handle-of pid)]
    (not-empty (.orElse (.commandLine (.info h)) ""))))

(defn process-command-line
  "The command line of `pid`: `ps` first, ProcessHandle second."
  [pid]
  (or (ps-command-line pid) (handle-command-line pid)))

(defn own-process
  "This JVM's pid and start time — what a lock records as its owner."
  []
  (let [pid (.pid (java.lang.ProcessHandle/current))]
    {:pid pid :pid-started-at (process-started-at pid)}))

;; -----------------------------------------------------------------------------
;; Identity: is the browser on the port this costume's?
;; -----------------------------------------------------------------------------

(defn- canonical
  "The canonical spelling of absolute path `p` (links, `.`, `..` and a
   trailing slash resolved), or nil for a relative or unreadable one."
  [p]
  (when (and p (str/starts-with? p "/"))
    (try (.getCanonicalPath (java.io.File. ^String p))
         (catch Exception _ nil))))

(defn- user-data-dir-candidates
  "Every spelling `--user-data-dir=` could carry in `command-line`. `ps`
   joins arguments with spaces, so a value is tried at each word boundary
   up to the next ` --` (a path with spaces, then the shorter prefixes)."
  [command-line]
  (for [[_ v] (re-seq #"(?:^|\s)--user-data-dir=(.*?)(?=\s--|$)" command-line)
        :let [words (str/split v #" ")]
        n (range (count words) 0 -1)]
    (str/join " " (take n words))))

(defn names-profile?
  "Whether `command-line` passes `--user-data-dir=` naming `profile-dir`:
   the whole argument, not a prefix of a longer path, compared canonically
   so another spelling of the same folder (a link, `..`, a trailing slash)
   is the same folder (sl-7zno b). Reads the file system for the canonical
   spelling; a relative value never matches."
  [command-line profile-dir]
  (boolean
   (when (and command-line profile-dir)
     (let [want (or (canonical profile-dir) profile-dir)]
       (some (fn [v] (or (= v profile-dir) (= (canonical v) want)))
             (user-data-dir-candidates command-line))))))

(defn browser-identity
  "Who serves the costume's debug port. Every listener lsof names for the
   port number is read (sl-2vvx: one on 127.0.0.1 and another on ::1 are
   two pids), in this order:
   - `{:status :ours :pid :started-at}` — one of them runs on this
     costume's profile folder
   - `{:status :unknown :why :command-line-unreadable :pid}` — one of them
     has a command line that cannot be read: it may be this costume's
     (sl-7zno b), so it is never called a stranger
   - `{:status :stranger :pid}` — something else owns the port
   - `{:status :none}` — nothing listens and CDP does not answer
   - `{:status :unknown :why :no-lsof}` — CDP answers but no owner can be
     listed (no lsof); wear and launch proceed as before this check
     existed and say so"
  [{:keys [debug-port user-data-dir]}]
  (let [pids (chrome/port-listener-pids debug-port)]
    (if (empty? pids)
      (if (= :alive (:status (chrome/probe-cdp debug-port {:timeout-ms 300})))
        {:status :unknown :why :no-lsof}
        {:status :none})
      (let [read (mapv (fn [pid] [pid (process-command-line pid)]) pids)]
        (if-let [[pid] (some (fn [[_ cl :as e]] (when (names-profile? cl user-data-dir) e)) read)]
          {:status :ours :pid pid :started-at (process-started-at pid)}
          (if-let [[pid] (some (fn [[_ cl :as e]] (when (nil? cl) e)) read)]
            {:status :unknown :why :command-line-unreadable :pid pid}
            {:status :stranger :pid (first pids)}))))))

;; -----------------------------------------------------------------------------
;; Custody: who opened it
;; -----------------------------------------------------------------------------

(defn now-iso [] (str (Instant/now)))

(defn hand-opened
  "An `:open-for` value for a browser a person opened, through `via`
   (\"sl costume init\", \"sl costume launch\", \"the REPL\")."
  [via]
  {:by :hand :via via :at (now-iso)})

(defn run-opened
  "An `:open-for` value for a browser a run launched."
  [run-id]
  {:by :run :run-id run-id :at (now-iso)})

(defn handed-over
  "An `:open-for` value for a browser a person opened and then handed over
   to runs (`sl costume hand-over`, Chair ruling 2026-11-19): it stays open
   and logged in, and a run wears it without --take-costume. `via` names
   the door (\"sl costume hand-over\", \"the REPL\")."
  [via]
  {:by :handed-over :via via :at (now-iso)})

(defn opened-by
  "Who opened the costume's running browser, given its `meta` and an
   `:ours` identity. The record is trusted only while the port's owner is
   the recorded pid with the recorded start time; otherwise the browser was
   opened outside ShiftLefter's records, which counts as by hand. Pure."
  [{:keys [chrome-pid chrome-started-at open-for]} {:keys [pid started-at]}]
  (cond
    (and (= pid chrome-pid) chrome-started-at (= started-at chrome-started-at) open-for)
    open-for

    (and (= pid chrome-pid) (nil? chrome-started-at))
    {:by :hand :via "a launch from before custody was recorded" :at nil}

    :else
    {:by :hand :via "a launch outside ShiftLefter's records" :at started-at}))

(defn describe-opener
  "One phrase for an `:open-for` value: \"by hand (`sl costume launch`,
   2026-11-19T14:02:11Z)\", \"by hand, handed over to runs (sl costume
   hand-over, <at>)\" or \"by run <id>\". Pure."
  [{:keys [by via at run-id]}]
  (case by
    :run (str "by run " run-id (when at (str " at " at)))
    :handed-over (str "by hand, handed over to runs (" via (when at (str ", " at)) ")")
    (str "by hand (" via (when at (str ", " at)) ")")))

;; -----------------------------------------------------------------------------
;; The run in flight (set by the runner)
;; -----------------------------------------------------------------------------

(defonce ^:private run-state
  ;; nil outside a run (the REPL); {:run-id s :take #{kw} :held #{kw}} in one.
  (atom nil))

(defn current-run
  "The run in flight in this JVM, or nil (the REPL, or between runs)."
  []
  @run-state)

(defn taking?
  "Whether the run in flight was told `--take-costume NAME` for this costume."
  [costume-name]
  (contains? (:take @run-state) (keyword (name costume-name))))

;; -----------------------------------------------------------------------------
;; The worn-by lock
;; -----------------------------------------------------------------------------

(defn- lock-path [costume-name]
  (str (fs/path (wardrobe/costume-dir costume-name) "worn-by.edn")))

(defn- read-lock-text
  "The lock file's raw text, or nil when there is none."
  [costume-name]
  (try (slurp (lock-path costume-name))
       (catch java.io.FileNotFoundException _ nil)))

(defn- parse-lock [text]
  (when text
    (or (try (let [v (edn/read-string text)] (when (map? v) v))
             (catch Exception _ nil))
        {:unreadable true})))

(defn read-lock
  "The lock's owner map, or nil when there is no lock. An unreadable lock
   reads as `{:unreadable true}`."
  [costume-name]
  (parse-lock (read-lock-text costume-name)))

(defn take-over-stale!
  "Clear a lock judged stale from its text `judged-text`, safely against a
   second process doing the same (Tower F1 on sl-3j7c). Two runs can read
   the same dead owner; a plain delete then let the slower one delete the
   faster one's FRESH lock, and both believed they held it. Instead the
   lock is moved aside atomically (a rename, so exactly one mover gets any
   given file), and the moved file is checked: still the dead owner's text
   → deleted, `:taken`; anything else (another run's fresh lock) → put
   back with a hard link that fails if a lock exists again, `:changed`;
   no lock to move → `:gone`. The caller then tries to create its own.

   Bound: in a three-way race where a third run has created a lock while a
   fresh one is set aside, the put-back finds a lock present and the
   set-aside one is dropped; its owner then wears without a file. Two runs
   racing on one dead lock is the case this closes."
  [costume-name judged-text]
  (let [lock (fs/path (lock-path costume-name))
        aside (fs/path (str lock ".stale." (.pid (java.lang.ProcessHandle/current)) "." (System/nanoTime)))]
    (try
      (Files/move lock aside (into-array java.nio.file.CopyOption [java.nio.file.StandardCopyOption/ATOMIC_MOVE]))
      (let [moved (slurp (str aside))]
        (if (= moved judged-text)
          (do (Files/delete aside) :taken)
          (do (try (Files/createLink lock aside)
                   (catch FileAlreadyExistsException _ nil))
              (Files/deleteIfExists aside)
              :changed)))
      (catch java.nio.file.NoSuchFileException _ :gone))))

(defn lock-owner-alive?
  "Whether the process holding `lock` is alive and still the process that
   took it: its pid alive with the recorded start time, and — when it is
   THIS JVM — a run id that is the run in flight here."
  [{:keys [pid pid-started-at run-id unreadable]}]
  (cond
    unreadable false
    (not (process-alive? pid)) false
    (not= pid-started-at (process-started-at pid)) false
    (= pid (:pid (own-process))) (= run-id (:run-id @run-state))
    :else true))

(defn- create-lock!
  "Atomically create the lock holding `owner`; true when created, false when
   a lock already exists."
  [costume-name owner]
  (let [target (fs/path (lock-path costume-name))
        tmp (fs/path (str target "." (:pid owner) "." (System/nanoTime) ".tmp"))]
    (spit (str tmp) (pr-str owner))
    (try
      (Files/createLink target tmp)
      true
      (catch FileAlreadyExistsException _ false)
      (finally
        (Files/deleteIfExists tmp)))))

(defn describe-lock
  "One phrase naming a lock's holder. Pure."
  [{:keys [run-id pid since]}]
  (str "run " run-id " (pid " pid (when since (str ", since " since)) ")"))

(defn acquire!
  "Take the worn-by lock for the run in flight. Returns `{:ok :held}`
   (already ours, or taken now), `{:ok :taken-over :from <owner>}` after
   clearing a dead owner's lock, or `{:error {:type :costume/worn-by-another
   ...}}` while a live owner holds it. Outside a run, `{:ok :no-run}`."
  [costume-name]
  (let [run @run-state
        k (keyword (name costume-name))]
    (cond
      (nil? run) {:ok :no-run}
      (contains? (:held run) k) {:ok :held}
      :else
      (let [owner (merge (own-process) {:run-id (:run-id run) :since (now-iso)})]
        (loop [attempt 0 took-over nil]
          (if (create-lock! costume-name owner)
            (do (swap! run-state update :held (fnil conj #{}) k)
                (if took-over {:ok :taken-over :from took-over} {:ok :held}))
            (let [text (read-lock-text costume-name)
                  existing (parse-lock text)]
              (cond
                (nil? existing) (if (< attempt 3) (recur (inc attempt) took-over) {:error {:type :costume/lock-failed :costume k :message (str "could not take the worn-by lock on costume " k)}})
                (and (lock-owner-alive? existing) (not (:unreadable existing)))
                {:error {:type :costume/worn-by-another
                         :costume k
                         :holder existing
                         :message (str "costume " k " is being worn by " (describe-lock existing)
                                       "; one wearer at a time")}}
                (< attempt 3)
                (if (= :taken (take-over-stale! costume-name text))
                  (do (binding [*out* *err*]
                        (println (str "ShiftLefter: costume " k "'s worn-by lock belonged to "
                                      (if (:unreadable existing) "an unreadable owner" (describe-lock existing))
                                      ", which is no longer running; taking it over.")))
                      (recur (inc attempt) existing))
                  ;; Another process moved first: look again.
                  (recur (inc attempt) took-over))
                :else {:error {:type :costume/lock-failed :costume k
                               :message (str "could not take the worn-by lock on costume " k)}}))))))))

(defn live-holder
  "The lock's owner when a LIVE process other than the run in flight holds
   it, else nil — what the REPL and `sl costume close` refuse on."
  [costume-name]
  (when-let [l (read-lock costume-name)]
    (when (and (not (:unreadable l))
               (lock-owner-alive? l)
               (not= (:run-id l) (:run-id @run-state)))
      l)))

(defn release!
  "Release the run in flight's lock on `costume-name`, if it holds it."
  [costume-name]
  (let [run @run-state
        k (keyword (name costume-name))
        l (read-lock costume-name)]
    (when (and run l (= (:run-id l) (:run-id run)) (= (:pid l) (:pid (own-process))))
      (Files/deleteIfExists (fs/path (lock-path costume-name))))
    (swap! run-state #(when % (update % :held disj k)))
    nil))

(defn begin-run!
  "Mark `run-id` as the run in flight; `take` is the set of costume names
   it was told to `--take-costume`."
  [run-id take]
  (reset! run-state {:run-id run-id
                     :take (into #{} (map #(keyword (name %))) take)
                     :held #{}}))

(defn end-run!
  "Release every lock the run in flight holds and forget it. Never throws."
  []
  (doseq [k (:held @run-state)]
    (try (release! k) (catch Throwable _ nil)))
  (reset! run-state nil)
  nil)

