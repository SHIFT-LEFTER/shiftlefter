(ns shiftlefter.costume
  "Costume lifecycle management.

   A costume is a named, durable, authenticated browser context. Its Chrome
   is a child of the owning JVM — what survives a JVM restart is the PROFILE
   and connection metadata (sl-t8bj: durability = profile + relaunch, via
   `connect-costume!`/`launch-costume!`, never a surviving process),
   stored in the project-scoped wardrobe at `.shiftlefter/wardrobe/<name>/`.

   ## Lifecycle Functions

   - `init-costume!` — Create new costume: allocate port, launch Chrome, connect
   - `connect-costume!` — Reconnect to existing costume (after JVM restart)
   - `destroy-costume!` — Delete costume once its browser is confirmed dead
     (refuses while live unless `{:force true}`)
   - `list-costumes` — List all costumes with their status

   ## Costume State

   Costumes transition through states:
   - `:initializing` — Being created
   - `:connected` — Chrome running, an attach active (WebDriver or Playwright)
   - `:disconnected` — Chrome running, but no active attach (needs reconnect)
   - `:dead` — Chrome not running (needs relaunch or destroy)

   ## Error Types

   - `:costume/already-exists` — init called for existing costume
   - `:costume/not-found` — connect/destroy called for nonexistent costume
   - `:costume/init-failed` — initialization failed (port/launch/connect)
   - `:costume/connect-failed` — connection to existing Chrome failed
   - `:costume/browser-live` — destroy refused: browser still serving the
     debug port (override with `{:force true}`)
   - `:costume/meta-unreadable` — destroy refused: browser-meta.edn missing or
     corrupt, so browser death cannot be confirmed (override with `{:force true}`)
   - `:costume/destroy-failed` — browser survived a forced kill; profile kept
   - `:costume/git-tracked` — costume dir is git-tracked (refuses to operate)"
  (:require [clojure.spec.alpha :as s]
            [clojure.spec.gen.alpha :as gen]
            [shiftlefter.adapters.registry :as registry]
            [shiftlefter.browser.chrome :as chrome]
            [shiftlefter.config.user :as user-config]
            [shiftlefter.costume.names :as names]
            [shiftlefter.costume.wardrobe :as wardrobe]
            [shiftlefter.costume.browser :as cbrowser]
            [shiftlefter.costume.custody :as custody])
  (:import [java.time Duration Instant]
           [java.time.format DateTimeParseException]))

;; -----------------------------------------------------------------------------
;; Error Helpers
;; -----------------------------------------------------------------------------

(defn- already-exists-error
  [costume-name]
  {:error {:type :costume/already-exists
           :message (str "Costume already exists: " (name costume-name))
           :data {:costume costume-name}}})

(defn- not-found-error
  [costume-name]
  ;; Surface the resolved wardrobe path that was searched — a misplaced costume
  ;; (e.g. created under a different SL_USER_CWD) is then immediately visible
  ;; instead of failing mysteriously.
  (let [searched (wardrobe/costume-dir costume-name)]
    {:error {:type :costume/not-found
             :message (str "Costume not found: " (name costume-name)
                           " (searched: " searched ")")
             :data {:costume costume-name :searched-path searched}}}))

(defn- invalid-name-error
  "sl-a8j1: a name that is not a costume name — refused before any path is
   made of it (`names/valid-costume-name?`)."
  [costume-name]
  {:error {:type :costume/invalid-name
           :message (names/invalid-name-message costume-name)
           :data {:costume costume-name}}})

(defmacro ^:private with-costume-name
  "Run `body` only when `costume-name` is a costume name; otherwise answer
   `invalid-name-error`. Every public verb's body sits inside one."
  [costume-name & body]
  `(if (names/valid-costume-name? ~costume-name)
     (do ~@body)
     (invalid-name-error ~costume-name)))

(defn- init-failed-error
  [costume-name reason data]
  {:error {:type :costume/init-failed
           :message (str "Failed to initialize costume " (name costume-name) ": " reason)
           :data (merge {:costume costume-name} data)}})

(defn- connect-failed-error
  [costume-name reason data]
  {:error {:type :costume/connect-failed
           :message (str "Failed to connect to costume " (name costume-name) ": " reason)
           :data (merge {:costume costume-name} data)}})

(defn- relaunch-failed-error
  [costume-name reason data]
  {:error {:type :costume/relaunch-failed
           :message (str "Failed to relaunch costume " (name costume-name) ": " reason)
           :data (merge {:costume costume-name} data)}})

(defn- git-tracked-error
  [costume-name path]
  {:error {:type :costume/git-tracked
           :message (str "refusing to use a git-tracked costume dir `" path
                         "` — costumes hold live credentials; add "
                         "`.shiftlefter/wardrobe/` to .gitignore")
           :data {:costume costume-name :path path}}})

(defn- browser-live-error
  [costume-name port live-pid recorded-pid]
  {:error {:type :costume/browser-live
           :message (str "Costume " (name costume-name) "'s browser is still running ("
                         (if live-pid (str "pid " live-pid) "pid unknown")
                         ", port " port ") — not destroying. "
                         "Close it yourself, or destroy with force.")
           :data {:costume costume-name
                  :port port
                  :pid live-pid
                  :recorded-pid recorded-pid}}})

(defn- owner-unreadable-said
  "Why the owner of a costume's port cannot be read, for an `:unknown`
   identity: no lsof, or a listener whose command line cannot be read
   (sl-7zno b)."
  [ident]
  (if (= :command-line-unreadable (:why ident))
    (str "the command line of pid " (:pid ident) ", which listens on it, cannot be read")
    "its process cannot be read (is lsof installed?)"))

(defn- no-owner-said!
  "sl-v4vr, the warning sl-f42o promises: with no lsof the port's owner
   cannot be listed (`:unknown :no-lsof`), so custody's checks — a costume
   open by hand, another program on the port — cannot run. The Chair's
   11-20 ruling keeps wear and launch failing OPEN there (a later run onto
   the run's own still-open costume must work); this line says so, once
   per call, on stderr. `doing` is what happens next."
  [costume-name port ident doing]
  (when (= :no-lsof (:why ident))
    (binding [*out* *err*]
      (println (str "ShiftLefter: costume :" (name costume-name) " — the owner of port " port
                    " cannot be read (lsof is not installed), so custody's checks (a costume open"
                    " by hand, another program on the port) did not run; " doing ".")))))

(defn- owner-unreadable-error
  "A wear or a launch refused because a process listens on the costume's
   port and its command line cannot be read (sl-7zno b, J3): it may be this
   costume's Chrome or another program, so neither attaching (driving
   someone else's browser) nor launching (a second Chrome on the profile)
   is safe."
  [costume-name port ident]
  {:error {:type :costume/owner-unreadable
           :message (str "a process listens on costume :" (name costume-name) "'s port " port
                         ", but " (owner-unreadable-said ident)
                         "; not wearing or launching what cannot be shown to be this costume's browser")
           :data {:costume costume-name :port port :pid (:pid ident)}}})

(defn- port-held-error
  "An unforced destroy while another process holds the costume's port
   (sl-7zno): deleting the profile is refused unless forced."
  [costume-name port ident]
  {:error {:type :costume/port-held-by-another
           :message (str "the process on costume :" (name costume-name) "'s port " port " (pid "
                         (:pid ident) ") is not this costume's browser, so its own browser cannot"
                         " be shown to be closed; not destroying. Destroy with force to delete the"
                         " profile (nothing is killed)")
           :data {:costume costume-name :port port :pid (:pid ident)}}})

(defn- meta-unreadable-error
  [costume-name]
  {:error {:type :costume/meta-unreadable
           :message (str "Costume " (name costume-name) " has no readable browser-meta.edn"
                         " — cannot confirm its browser is dead; not destroying. "
                         "Close any browser it launched yourself, then destroy with "
                         "force to delete the profile.")
           :data {:costume costume-name}}})

(defn- destroy-failed-error
  [costume-name port still-pids]
  {:error {:type :costume/destroy-failed
           :message (str "Failed to destroy costume " (name costume-name)
                         ": browser still alive on port " port
                         " after kill; profile NOT deleted.")
           :data {:costume costume-name :port port :pids still-pids}}})

;; -----------------------------------------------------------------------------
;; Launching and custody (sl-3j7c, slice 3; sl-7q7w)
;; -----------------------------------------------------------------------------

(defn- launch-costume-chrome!
  "Launch the costume's Chrome on `port` against its persisted profile,
   ensure a window, and save the meta with its custody: the pid, the
   process start time, the port and `opener` as `:open-for`. The internal
   test-only launch arguments recorded at init (`:launch-args-internal`,
   which sl-n4wb's flag sets replace) ride every launch.

   Returns {:ok meta'} or the launch's {:errors ...}."
  [costume-name meta port opener opts]
  (let [launch-result (chrome/launch!
                       (cond-> {:port port
                                :user-data-dir (:user-data-dir meta)}
                         (:chrome-path opts) (assoc :chrome-path (:chrome-path opts))
                         (seq (:launch-args-internal meta)) (assoc :extra-args (:launch-args-internal meta))))]
    (if (:errors launch-result)
      launch-result
      (let [{:keys [pid port]} launch-result]
        (chrome/ensure-window! port)
        {:ok (wardrobe/save-costume-meta!
              costume-name
              (assoc meta
                     :debug-port port
                     :chrome-pid pid
                     :chrome-started-at (custody/process-started-at pid)
                     :open-for opener))}))))

(defn- refresh-custody!
  "The browser on the port is this costume's (identity `:ours`). When the
   record does not describe it (another pid or start time — a launch outside
   ShiftLefter's records, sl-7q7w's stale pid), true the record up: pid,
   start time, and `:open-for` as `custody/opened-by` judges it (by hand).
   Returns the meta, saved only when it changed."
  [costume-name meta ident]
  (let [opener (custody/opened-by meta ident)
        meta' (assoc meta
                     :chrome-pid (:pid ident)
                     :chrome-started-at (:started-at ident)
                     :open-for opener)]
    (if (= (select-keys meta [:chrome-pid :chrome-started-at :open-for])
           (select-keys meta' [:chrome-pid :chrome-started-at :open-for]))
      meta
      (wardrobe/save-costume-meta! costume-name meta'))))

(defn open-by-hand-error
  "The refusal a run gets for a costume a person opened (sl-3j7c, the
   Chair's ruling): it names the flag and who opened the costume and when,
   because an agent will hit it."
  [costume-name opener pid]
  (let [n (name costume-name)]
    {:error {:type :costume/open-by-hand
             :message (str "costume :" n " is open " (custody/describe-opener opener)
                           (when pid (str ", Chrome pid " pid))
                           "; a run does not wear a costume a person may be using."
                           " Hand it over with `sl costume hand-over " n "` (it stays open and logged in),"
                           " close it with `sl costume close " n "`, or rerun with"
                           " --take-costume " n)
             :data {:costume costume-name :open-for opener :pid pid}}}))

(defn- worn-error
  [costume-name holder]
  {:error {:type :costume/worn-by-another
           :message (str "costume :" (name costume-name) " is being worn by "
                         (custody/describe-lock holder) "; one wearer at a time")
           :data {:costume costume-name :holder holder}}})

(defn- this-opener
  "Who is opening a browser right now: the run in flight, or a hand
   (`via` names the door: \"the REPL\" when nothing more is known)."
  [via]
  (if-let [run (custody/current-run)]
    (custody/run-opened (:run-id run))
    (custody/hand-opened (or via "the REPL"))))

;; -----------------------------------------------------------------------------
;; Wearer Ownership (sl-34fu, generalized for sl-3j7c)
;;
;; Every costume attach used to leak its chromedriver: reset-ctxs!/clear!
;; deliberately skip persistent capabilities (sl-tss7) and destroy-costume!
;; only killed Chrome, so a long REPL session accumulated one live
;; WebDriver endpoint per connect/reconnect, all still pointed at the
;; authenticated Chrome (sl-34fu). The costume now OWNS its attach: each
;; successful attach adopts the new wearer and releases the one it
;; replaces; destroy releases the last. Since sl-3j7c a wearer is either
;; backend's attach — a WebDriver session with its ChromeDriver, or a
;; Playwright CDP connection — held as the `:release`/`:alive?` pair its
;; adapter's `:costume-attach` returned, so a daemon JVM never keeps a
;; Playwright connection past the next wear either.
;; -----------------------------------------------------------------------------

(defonce ^:private live-wearers
  ;; costume-name -> {:adapter kw :release (fn []) :alive? (fn []) :handle x}
  ;; :handle is the attach's raw driver (WebDriver) or browser (Playwright),
  ;; kept for identity checks only.
  (atom {}))

(defn- release-quietly!
  "Run a wearer's :release, never throwing (a release of an already-dead
   attach is a no-op by contract)."
  [{:keys [release]}]
  (when release
    (try (release) (catch Throwable _ nil))))

(defn- adopt-wearer!
  "Register `wearer` as `costume-name`'s owned attach and release the one it
   replaces (sl-34fu). Releasing ends the WebDriver session and stops its
   ChromeDriver, or disconnects Playwright; the costume's Chrome is never
   touched.

   ONE live wearer per costume is the contract. A caller holding a stale
   CostumeBrowser after a re-connect self-heals through its own
   auto-reconnect on next use — but two handles to the same costume used
   CONCURRENTLY (e.g. a live REPL browser plus wear provisioning of the
   same costume) will release each other's attaches alternately: reconnect
   thrash, not breakage. Don't drive one costume through two handles at
   once.

   nil `wearer` is a no-op — the registry only ever holds releasable
   attaches."
  [costume-name wearer]
  (when wearer
    (let [k (keyword (name costume-name))
          [old _] (swap-vals! live-wearers assoc k wearer)
          prior (get old k)]
      (when (and prior (not (identical? (:handle prior) (:handle wearer))))
        (release-quietly! prior))))
  nil)

(defn- release-wearer!
  "Release and forget `costume-name`'s owned attach, if any (sl-34fu).
   Called from `delete-and-report!` — the single funnel every destroy
   SUCCESS passes through — so a destroyed costume leaves no live attach
   behind. A destroy that FAILS (browser survived the kill) keeps the
   handle, matching the kept profile."
  [costume-name]
  (let [k (keyword (name costume-name))
        [old _] (swap-vals! live-wearers dissoc k)]
    (when-let [prior (get old k)]
      (release-quietly! prior)))
  nil)

(defn- end-wearer!
  "How the run's end lets go of one costume's attach: the wearer's own
   `:release` — WebDriver ends the session and stops the ChromeDriver it
   spawned, by that driver's own handle (`session/quit-driver!`);
   Playwright disconnects and closes its driver. Neither closes the
   costume's Chrome (ChromeDriver does not close a browser it attached to
   through debuggerAddress; a CDP Browser.close disconnects). The ONE place
   to change if a live check shows that ending an attached session closes
   Chrome: stop the driver process without ending the session instead."
  [costume-name]
  (release-wearer! costume-name))

(defn end-run!
  "The end of a run (the runner's finally, every exit path; sl-8j8g):
   release the attach of every costume the run in flight holds the worn-by
   lock on, then release the locks and forget the run (`custody/end-run!`).
   Before, a :persistent costume capability was skipped by scenario
   clean-up and nothing released it, so a cold run left its ChromeDriver
   running after exit (parent pid 1), attached to the logged-in Chrome; under
   the daemon the attach outlived the lock until the daemon stopped. Now
   the attach goes with the lock. A wearer the REPL holds (no run, no lock)
   is untouched. Never throws."
  []
  (doseq [k (:held (custody/current-run))]
    (try (end-wearer! k) (catch Throwable _ nil)))
  (custody/end-run!))

(defn custody-snapshot
  "Read-only view of the live-wearers registry (sl-s35y, Warden W6 ruled:
   custody made VISIBLE — the behavior stands). One entry per costume this
   JVM currently holds an attach for:
   `{:costume kw :adapter kw :driver-alive? true|false|nil}` — for
   WebDriver, whether its ChromeDriver process is alive; for Playwright,
   whether its CDP connection is up; nil = the attach exposed no such read.
   Pure read — never releases, never pings the session; safe to call from
   `sl daemon status` at any time."
  []
  (vec (for [[costume {:keys [adapter alive?]}] (sort-by key @live-wearers)]
         {:costume costume
          :adapter adapter
          :driver-alive? (when alive? (try (alive?) (catch Throwable _ nil)))})))

;; -----------------------------------------------------------------------------
;; Wearing: attach through the interface's adapter (sl-3j7c)
;; -----------------------------------------------------------------------------

(def ^:private adapter-labels
  {:etaoin "WebDriver" :playwright "Playwright"})

(defn- adapter-label [adapter]
  (get adapter-labels adapter (str "adapter " (pr-str adapter))))

(defn- wear-opts
  "Normalize connect options: the adapter (default :etaoin — the REPL's
   bare call), the interface's config, and the registry to find the
   adapter's `:costume-attach` in."
  [opts]
  {:adapter (or (:adapter opts) :etaoin)
   :config (or (:config opts) {})
   :registry (or (:registry opts) registry/default-registry)})

(defn- wear!
  "Attach `costume-name` through its interface's adapter, relaunching the
   costume's Chrome first when it is not running. The one path every connect
   and reconnect takes (sl-3j7c; before, two copies, both WebDriver-only).

   In order:
   1. identity (`custody/browser-identity`): a stranger on the costume's
      port is never worn — the costume's Chrome is launched on a fresh port
      instead; nothing there means launch on the recorded port;
   2. custody, in a run only: a browser opened by hand is refused
      (`open-by-hand-error`) unless the run was told `--take-costume NAME`;
   3. the worn-by lock: a run takes it; the REPL refuses while a live run
      holds it, and takes none (a stated bound);
   4. the adapter's attach.

   Returns {:ok {:attached <the adapter's attach map> :port :pid}} or
   {:error {:reason <legible> :data ...}}, or {:error {:costume-error
   <a full costume error>}} for the refusals. On an attach that fails after
   a relaunch, the relaunched Chrome is killed; the costume is kept."
  [costume-name meta opts]
  (let [{:keys [adapter config registry]} opts
        attach (registry/costume-attach adapter registry)
        run (custody/current-run)
        attach! (fn [port]
                  (let [r (attach config port)]
                    (when-not (:error r)
                      (adopt-wearer! costume-name
                                     (-> (:ok r)
                                         (select-keys [:release :alive?])
                                         (assoc :adapter adapter
                                                :handle (or (:etaoin-driver (:ok r))
                                                            (:browser (:ok r)))))))
                    r))
        lock! (fn []
                (if run
                  (let [l (custody/acquire! costume-name)]
                    (when (:error l) {:error {:costume-error l}}))
                  (when-let [holder (custody/live-holder costume-name)]
                    {:error {:costume-error (worn-error costume-name holder)}})))
        launch-and-attach! (fn [port]
                             (let [launched (launch-costume-chrome! costume-name meta port
                                                                    (this-opener nil) opts)]
                               (if (:errors launched)
                                 {:error {:reason "Chrome relaunch failed" :data launched}}
                                 (let [{:keys [debug-port chrome-pid]} (:ok launched)
                                       r (attach! debug-port)]
                                   (if (:error r)
                                     (do (chrome/kill-by-pid! chrome-pid)
                                         {:error {:reason (str (adapter-label adapter) " connection failed") :data r}})
                                     {:ok {:attached (:ok r) :port debug-port :pid chrome-pid}})))))]
    (if (nil? attach)
      {:error {:reason (str (adapter-label adapter) " cannot wear a costume (its registry"
                            " entry has no :costume-attach)")
               :data {:adapter adapter}}}
      (let [ident (custody/browser-identity meta)]
        (case (:status ident)
          (:ours :unknown)
          (let [meta' (if (= :ours (:status ident)) (refresh-custody! costume-name meta ident) meta)
                opener (:open-for meta')]
            (no-owner-said! costume-name (:debug-port meta) ident "wearing what answers on it")
            (cond
              (= :command-line-unreadable (:why ident))
              {:error {:costume-error (owner-unreadable-error costume-name (:debug-port meta) ident)}}

              (and run (= :ours (:status ident)) (= :hand (:by opener))
                   (not (custody/taking? costume-name)))
              {:error {:costume-error (open-by-hand-error costume-name opener (:pid ident))}}

              :else
              (or (lock!)
                  (do (chrome/ensure-window! (:debug-port meta'))
                      (let [r (attach! (:debug-port meta'))]
                        (if (:error r)
                          {:error {:reason (str (adapter-label adapter) " connection failed") :data r}}
                          {:ok {:attached (:ok r) :port (:debug-port meta') :pid (:chrome-pid meta')}}))))))

          :none
          (or (lock!) (launch-and-attach! (:debug-port meta)))

          :stranger
          (or (lock!)
              (let [port (chrome/allocate-port)]
                (if (:errors port)
                  {:error {:reason (str "the costume's port " (:debug-port meta) " is taken by another"
                                        " process (pid " (:pid ident) ") and no other port is free")
                           :data port}}
                  (do (binding [*out* *err*]
                        (println (str "ShiftLefter: costume :" (name costume-name) "'s port "
                                      (:debug-port meta) " is held by another process (pid "
                                      (:pid ident) ", not this costume's browser); launching it on port "
                                      port " instead.")))
                      (launch-and-attach! port))))))))))

(declare do-reconnect)

(defn- costume-browser
  "Wrap an attach's browser so a lost attach reconnects through the same
   adapter (sl-3j7c)."
  [costume-name attached opts]
  (cbrowser/make-costume-browser (:browser attached)
                                 costume-name
                                 (fn [n] (do-reconnect n opts))
                                 (:dead-connection? attached)))

(defn- do-reconnect
  "Internal reconnect function for CostumeBrowser: attach again through the
   same adapter (relaunching a dead Chrome). Returns the raw browser on
   success, nil on failure."
  ([costume-name]
   (do-reconnect costume-name {}))
  ([costume-name opts]
   (when (wardrobe/costume-exists? costume-name)
     (when-let [meta (wardrobe/load-costume-meta costume-name)]
       (let [r (wear! costume-name meta (wear-opts opts))]
         (when-not (:error r)
           (get-in r [:ok :attached :browser])))))))
;; -----------------------------------------------------------------------------
;; Lifecycle: Init
;; -----------------------------------------------------------------------------

(defn init-costume!
  "Initialize a new costume (launch-only).

   Creates the costume directory, allocates a debug port, launches a PRISTINE
   Chrome for the human to log into, and saves metadata with its custody
   (opened by hand, sl-3j7c). It does NOT attach — the contract is: you log
   into a clean browser, then hand it over (`hand-over-costume!`: it stays
   open and logged in, a session cookie included) and a run wears it. A
   run refuses a costume still open by hand unless it is handed over,
   closed (`close-costume!`, a clean shutdown; a session cookie is lost),
   or the run is told `--take-costume`.
   Refuses if the costume dir is git-tracked, and ensures
   `.shiftlefter/wardrobe/` is gitignored.

   Options:
   - `:chrome-path` — explicit Chrome binary path (default: auto-detect)
   - `:opened-via` — the door, recorded in custody (\"sl costume init\";
     default \"the REPL\")
   - `:extra-args` — INTERNAL, test-only (the live tests' headless
     costumes): launch arguments recorded as `:launch-args-internal` and
     used at every later launch. Not in config or the CLI; sl-n4wb's flag
     sets replace it.

   Returns:
   - Success: `{:status :launched
                :costume <name>
                :port <int>
                :pid <long>}`
   - Error: `{:error {:type :costume/... ...}}`

   Examples:
   ```clojure
   (init-costume! :finance)
   ;; => {:status :launched :costume :finance :port 51234 :pid 12345}
   ;; Log in, then (hand-over-costume! :finance); a run wears it from there.
   ```"
  ([costume-name]
   (init-costume! costume-name {}))
  ([costume-name opts]
   ;; Merge with user config (user config is lower priority)
   (with-costume-name costume-name
     (let [opts (user-config/merge-with-user-config opts)
           dir (wardrobe/costume-dir costume-name)]
       (cond
         ;; Refuse to operate on a git-tracked costume dir (holds live credentials)
         (wardrobe/git-tracked? dir)
         (git-tracked-error costume-name dir)

         ;; Check if costume already exists
         (wardrobe/costume-exists? costume-name)
         (already-exists-error costume-name)

         :else
         (do
           ;; Convenience: ensure the wardrobe is gitignored in this project
           (wardrobe/ensure-gitignored!)
           (let [port-result (chrome/allocate-port)]
             (if (:errors port-result)
               (init-failed-error costume-name "No port available" port-result)
               (let [_costume-dir (wardrobe/ensure-dirs! costume-name)
                     meta {:debug-port port-result
                           :chrome-pid 0
                           :user-data-dir (wardrobe/chrome-profile-dir costume-name)}
                     meta (cond-> meta
                            (seq (:extra-args opts)) (assoc :launch-args-internal (vec (:extra-args opts))))
                     launched (launch-costume-chrome! costume-name meta port-result
                                                      (custody/hand-opened (or (:opened-via opts) "the REPL"))
                                                      opts)]
                 (if (:errors launched)
                   ;; Launch failed — clean up costume
                   (do
                     (wardrobe/delete-costume! costume-name)
                     (init-failed-error costume-name "Chrome launch failed" launched))
                   (let [{:keys [debug-port chrome-pid]} (:ok launched)]
                     {:status :launched
                      :costume costume-name
                      :port debug-port
                      :pid chrome-pid})))))))))))

;; -----------------------------------------------------------------------------
;; Lifecycle: Connect
;; -----------------------------------------------------------------------------

(defn connect-costume!
  "Connect to (wear) an existing costume.

   Loads saved metadata, checks if Chrome is alive, and attaches through the
   interface's adapter (sl-3j7c): a WebDriver session (`:etaoin`, the
   default — the REPL's bare call) or a Playwright CDP connection to the
   browser's default context (`:playwright`). If Chrome is dead, relaunches
   it. Refuses if the costume dir is git-tracked.

   Options:
   - `:adapter`  — the interface's adapter (default `:etaoin`)
   - `:config`   — the interface's `:config` (the adapter reads its own keys:
                   WebDriver `:adapter-opts :path-driver`, Playwright `:members`)
   - `:registry` — the registry holding the adapter's `:costume-attach`
                   (default `registry/default-registry`)

   Returns:
   - Success: `{:status :connected
                :costume <name>
                :port <int>
                :pid <long>
                :adapter <kw>
                :browser <CostumeBrowser>}`
   - Error: `{:error {:type :costume/... ...}}`

   Examples:
   ```clojure
   ;; After JVM restart
   (connect-costume! :finance)
   ;; => {:status :connected :costume :finance :port 51234 ...}
   (connect-costume! :finance {:adapter :playwright})
   ```"
  ([costume-name]
   (connect-costume! costume-name {}))
  ([costume-name opts]
   (with-costume-name costume-name
     (let [dir (wardrobe/costume-dir costume-name)
           opts (wear-opts opts)]
       (cond
         ;; Refuse to operate on a git-tracked costume dir
         (wardrobe/git-tracked? dir)
         (git-tracked-error costume-name dir)

         ;; Check if costume exists
         (not (wardrobe/costume-exists? costume-name))
         (not-found-error costume-name)

         :else
         (if-let [meta (wardrobe/load-costume-meta costume-name)]
           (let [r (wear! costume-name meta opts)]
             (cond
               (get-in r [:error :costume-error])
               (get-in r [:error :costume-error])

               (:error r)
               (connect-failed-error costume-name (get-in r [:error :reason])
                                     (get-in r [:error :data]))

               :else
               (let [{:keys [attached port pid]} (:ok r)]
                 {:status :connected
                  :costume costume-name
                  :port port
                  :pid pid
                  :adapter (:adapter opts)
                  :browser (costume-browser costume-name attached opts)})))
           (not-found-error costume-name)))))))
;; -----------------------------------------------------------------------------
;; Lifecycle: Launch (sl-2de7's relaunch, renamed by sl-3j7c) and Close
;; -----------------------------------------------------------------------------

(defn- relaunch-failed-error*
  [costume-name launched]
  (relaunch-failed-error costume-name "Chrome launch failed" launched))

(defn launch-costume!
  "Launch an EXISTING costume's Chrome for a person — to log in again, or
   to look — with nothing attached (sl-2de7's relaunch, renamed `launch` by
   sl-3j7c; no alias). A later run refuses it while it is open by hand
   (unless `--take-costume`); `hand-over-costume!` gives it to runs still
   open, `close-costume!` shuts it down cleanly. Launching a running
   browser takes it back, whoever opened it (a run, or a hand-over): it is
   recorded by hand again, so the next run asks (sl-yjjg).

   - The costume's own browser already running: idempotent
     `{:status :already-running ...}` — a window is ensured, the record trued
     up when it did not describe that browser (sl-7q7w). Never kills a
     running browser.
   - Not running: launches against the persisted profile and records
     custody: opened by hand, through `:opened-via` (default \"the REPL\").
   - Another process holds the costume's port: launches on a fresh port and
     records it.

   Options:
   - `:chrome-path` — explicit Chrome binary path (default: auto-detect)
   - `:opened-via` — the door recorded in custody (\"sl costume launch\")

   Returns:
   - `{:status :launched :costume <name> :port <int> :pid <long>}`
   - `{:status :already-running :costume <name> :port <int> :pid <long>}`
   - Error: `{:error {:type :costume/not-found | :costume/git-tracked
                      | :costume/relaunch-failed
                      | :costume/worn-by-another (a live run wears it: refused,
                        nothing written, sl-goml)
                      | :costume/owner-unreadable (a listener on its port whose
                        command line cannot be read, sl-7zno) ...}}`"
  ([costume-name]
   (launch-costume! costume-name {}))
  ([costume-name opts]
   (with-costume-name costume-name
     (let [opts (user-config/merge-with-user-config opts)
           dir (wardrobe/costume-dir costume-name)]
       (cond
         (wardrobe/git-tracked? dir)
         (git-tracked-error costume-name dir)

         (not (wardrobe/costume-exists? costume-name))
         (not-found-error costume-name)

         :else
         (if-let [meta (wardrobe/load-costume-meta costume-name)]
           (if-let [holder (custody/live-holder costume-name)]
             ;; sl-goml: a live run wears it — launch would answer
             ;; already-running and rewrite the record to opened by hand,
             ;; and that run's next reconnect would meet its own refusal.
             ;; Refused, the holder named, nothing written.
             (worn-error costume-name holder)
           (let [ident (custody/browser-identity meta)
                 opener (custody/hand-opened (or (:opened-via opts) "the REPL"))
                 launched! (fn [port]
                             (let [launched (launch-costume-chrome! costume-name meta port opener opts)]
                               (if (:errors launched)
                                 (relaunch-failed-error* costume-name launched)
                                 {:status :launched
                                  :costume costume-name
                                  :port (:debug-port (:ok launched))
                                  :pid (:chrome-pid (:ok launched))})))]
             (case (:status ident)
               (:ours :unknown)
               (if (= :command-line-unreadable (:why ident))
                 (owner-unreadable-error costume-name (:debug-port meta) ident)
               (let [_ (no-owner-said! costume-name (:debug-port meta) ident
                                       "treating what answers on it as the costume's browser")
                     meta' (if (= :ours (:status ident)) (refresh-custody! costume-name meta ident) meta)
                     ;; A person launching a running browser takes it back:
                     ;; recorded by hand again, whoever opened it (a run, or a
                     ;; hand-over) — launch is the re-login door, and a person
                     ;; in the window is what custody protects (sl-yjjg).
                     meta' (if (and (= :ours (:status ident))
                                    (not= :hand (get-in meta' [:open-for :by])))
                             (wardrobe/save-costume-meta! costume-name (assoc meta' :open-for opener))
                             meta')]
                 (chrome/ensure-window! (:debug-port meta'))
                 {:status :already-running
                  :costume costume-name
                  :port (:debug-port meta')
                  :pid (:chrome-pid meta')}))

               :none (launched! (:debug-port meta))

               :stranger (let [port (chrome/allocate-port)]
                           (if (:errors port)
                             (relaunch-failed-error costume-name "no free port" port)
                             (launched! port))))))
           (not-found-error costume-name)))))))

(def ^:private default-close-wait-ms
  "How long `close-costume!` waits for Chrome to exit after Browser.close."
  10000)

(defn- wait-for-exit
  [pid ms]
  (let [deadline (+ (System/currentTimeMillis) ms)]
    (loop []
      (cond
        (not (custody/process-alive? pid)) true
        (> (System/currentTimeMillis) deadline) false
        :else (do (Thread/sleep 50) (recur))))))

(defn close-costume!
  "Shut a costume's Chrome down cleanly (sl-3j7c): CDP `Browser.close` over
   the browser's own websocket, so Chrome writes its cookies to disk — a
   kill loses unflushed ones (measured). A SESSION cookie (one with no
   expiry) does not survive a close and a later launch: it lives as long as
   the Chrome process (measured; the app's choice, not ours).

   Refuses:
   - while a live run wears it (the worn-by lock);
   - when the browser on the costume's port is not this costume's (it is
     never closed);
   - when the port's owner cannot be read (no lsof).
   Never kills: if Chrome has not exited within `:wait-ms` (default 10 s),
   an error names the pid and leaves it running.

   Returns `{:status :closed ...}`, `{:status :not-running ...}`, or
   `{:error {:type :costume/worn-by-another | :costume/not-ours
   | :costume/close-unverifiable | :costume/close-failed
   | :costume/close-timed-out ...}}`."
  ([costume-name]
   (close-costume! costume-name {}))
  ([costume-name {:keys [wait-ms] :or {wait-ms default-close-wait-ms}}]
   (with-costume-name costume-name
     (let [dir (wardrobe/costume-dir costume-name)
           n (name costume-name)]
       (cond
         (wardrobe/git-tracked? dir) (git-tracked-error costume-name dir)
         (not (wardrobe/costume-exists? costume-name)) (not-found-error costume-name)
         :else
         (if-let [meta (wardrobe/load-costume-meta costume-name)]
           (if-let [holder (custody/live-holder costume-name)]
             (worn-error costume-name holder)
             (let [ident (custody/browser-identity meta)
                   port (:debug-port meta)]
               (case (:status ident)
                 :none
                 {:status :not-running :costume costume-name :port port}

                 :stranger
                 {:error {:type :costume/not-ours
                          :message (str "the process on costume :" n "'s port " port " (pid "
                                        (:pid ident) ") is not this costume's browser; not closing it")
                          :data {:costume costume-name :port port :pid (:pid ident)}}}

                 :unknown
                 {:error {:type :costume/close-unverifiable
                          :message (str "a browser answers on costume :" n "'s port " port
                                        " but " (owner-unreadable-said ident) ";"
                                        " not closing what cannot be shown to be this costume's")
                          :data {:costume costume-name :port port}}}

                 :ours
                 (let [sent (chrome/send-browser-close! port)]
                   (if (:error sent)
                     {:error {:type :costume/close-failed
                              :message (str "could not ask costume :" n "'s Chrome to close: "
                                            (get-in sent [:error :message]))
                              :data {:costume costume-name :pid (:pid ident)}}}
                     (if (wait-for-exit (:pid ident) wait-ms)
                       (do (release-wearer! costume-name)
                           (wardrobe/save-costume-meta! costume-name
                                                        (-> meta
                                                            (assoc :chrome-pid (:pid ident))
                                                            (dissoc :chrome-started-at :open-for)))
                           {:status :closed :costume costume-name :pid (:pid ident)})
                       {:error {:type :costume/close-timed-out
                                :message (str "costume :" n "'s Chrome (pid " (:pid ident)
                                              ") was asked to close and is still running after "
                                              wait-ms " ms; it was not killed")
                                :data {:costume costume-name :pid (:pid ident)}}}))))))
           (not-found-error costume-name)))))))

(defn hand-over-costume!
  "A person says \"I'm done; runs may wear it\" (Chair ruling 2026-11-19,
   sl-3j7c). The browser stays open and logged in; only its custody
   changes, to `{:by :handed-over ...}`, and a run then wears it without
   --take-costume. Unlike a close, it keeps a session-cookie login: the
   Chrome process that holds the session cookie keeps running. A later
   `launch` records it as opened by hand again (`init` refuses a costume
   that exists).

   Checks identity first, the same as close. Refuses:
   - while a live run wears it (the worn-by lock): nothing to hand over;
   - when it is not running;
   - when the browser on the costume's port is not this costume's;
   - when the port's owner cannot be read (no lsof).

   Options: `:via` — the door recorded (default \"the REPL\").

   Returns `{:status :handed-over :costume <name> :port <int> :pid <long>}`
   or `{:error {:type :costume/worn-by-another | :costume/not-running
   | :costume/not-ours | :costume/hand-over-unverifiable ...}}`."
  ([costume-name]
   (hand-over-costume! costume-name {}))
  ([costume-name {:keys [via]}]
   (with-costume-name costume-name
     (let [dir (wardrobe/costume-dir costume-name)
           n (name costume-name)]
       (cond
         (wardrobe/git-tracked? dir) (git-tracked-error costume-name dir)
         (not (wardrobe/costume-exists? costume-name)) (not-found-error costume-name)
         :else
         (if-let [meta (wardrobe/load-costume-meta costume-name)]
           (if-let [holder (custody/live-holder costume-name)]
             (worn-error costume-name holder)
             (let [ident (custody/browser-identity meta)
                   port (:debug-port meta)]
               (case (:status ident)
                 :none
                 {:error {:type :costume/not-running
                          :message (str "costume :" n " is not running; there is nothing to hand over."
                                        " Open it with `sl costume launch " n "`, log in, then hand it over")
                          :data {:costume costume-name :port port}}}

                 :stranger
                 {:error {:type :costume/not-ours
                          :message (str "the process on costume :" n "'s port " port " (pid "
                                        (:pid ident) ") is not this costume's browser; not handing it over")
                          :data {:costume costume-name :port port :pid (:pid ident)}}}

                 :unknown
                 {:error {:type :costume/hand-over-unverifiable
                          :message (str "a browser answers on costume :" n "'s port " port
                                        " but " (owner-unreadable-said ident) ";"
                                        " not handing over what cannot be shown to be this costume's")
                          :data {:costume costume-name :port port}}}

                 :ours
                 (do (wardrobe/save-costume-meta! costume-name
                                                  (assoc meta
                                                         :chrome-pid (:pid ident)
                                                         :chrome-started-at (:started-at ident)
                                                         :open-for (custody/handed-over (or via "the REPL"))))
                     {:status :handed-over :costume costume-name :port port :pid (:pid ident)}))))
           (not-found-error costume-name)))))))

;; -----------------------------------------------------------------------------
;; Lifecycle: Destroy
;; -----------------------------------------------------------------------------

(defn- delete-and-report!
  "Delete the costume directory and build the success value. Also releases
   the costume's owned attach (sl-34fu) — this is the single
   funnel every destroy success passes through, so no destroyed costume
   leaves a live driver endpoint behind."
  [costume-name]
  (release-wearer! costume-name)
  (wardrobe/delete-costume! costume-name)
  {:status :destroyed
   :costume costume-name})

(defn- costumes-own-pid?
  "Whether `pid` is a live process running on this costume's profile folder
   (its command line, read with ps first: no lsof needed). The one test a
   kill must pass (sl-5fn5): only the costume's own browser is ever killed."
  [pid {:keys [user-data-dir]}]
  (boolean (and pid (custody/process-alive? pid)
                (custody/names-profile? (custody/process-command-line pid) user-data-dir))))

(defn- force-destroy-live!
  "Kill the costume's OWN browser (`pid`, shown by its profile folder), ask
   who serves the port again, and only then delete the profile: nothing, or
   another process (not this costume's browser), means deleted. If this
   costume's browser survives the kill, refuses to delete and reports
   :costume/destroy-failed. Never kills any other process (sl-5fn5)."
  [costume-name {:keys [debug-port] :as meta} pid]
  (chrome/kill-by-pid! pid)
  (let [after (custody/browser-identity meta)]
    (if (#{:none :stranger} (:status after))
      (delete-and-report! costume-name)
      (destroy-failed-error costume-name debug-port (chrome/port-listener-pids debug-port)))))

(defn- destroy-with-meta!
  "Destroy dispatch once metadata loaded (sl-5fn5): who serves the debug
   port is decided by `custody/browser-identity` — the same check wear,
   close and hand-over make — never by any listener, and never by the
   recorded :chrome-pid alone (sl-7q7w).

   - a live run wears it: refused, force or not;
   - nothing on the port: the profile is deleted and nothing is killed;
   - another process (not this costume's browser): refused unless forced
     (sl-7zno); force deletes the profile and kills nothing;
   - this costume's browser: refused unless forced; force kills that pid;
   - a browser whose owner cannot be read (no lsof): refused unless forced;
     force kills the recorded pid only when its command line names this
     costume's profile, and refuses otherwise."
  [costume-name {:keys [debug-port chrome-pid] :as meta} force?]
  (if-let [holder (custody/live-holder costume-name)]
    (worn-error costume-name holder)
    (let [ident (custody/browser-identity meta)]
      (case (:status ident)
        :none (delete-and-report! costume-name)

        ;; sl-7zno: refused unless forced — a misread identity here deleted
        ;; a live profile and reported it was left alone.
        :stranger
        (if force?
          (-> (delete-and-report! costume-name)
              (assoc :port-held-by {:port debug-port :pid (:pid ident)}))
          (port-held-error costume-name debug-port ident))

        :ours
        (if force?
          (force-destroy-live! costume-name meta (:pid ident))
          (browser-live-error costume-name debug-port (:pid ident) chrome-pid))

        :unknown
        (cond
          (not force?) (browser-live-error costume-name debug-port nil chrome-pid)
          (costumes-own-pid? chrome-pid meta) (force-destroy-live! costume-name meta chrome-pid)
          :else
          {:error {:type :costume/destroy-unverifiable
                   :message (str "a browser answers on costume :" (name costume-name) "'s port "
                                 debug-port " but " (owner-unreadable-said ident) ","
                                 " and the recorded pid " chrome-pid " is not running on this"
                                 " costume's profile; not killing what cannot be shown to be this"
                                 " costume's browser, and not deleting the profile under it")
                   :data {:costume costume-name :port debug-port :recorded-pid chrome-pid}}})))))

(defn destroy-costume!
  "Destroy a costume.

   Verifies the costume's browser is actually dead before deleting anything:
   liveness truth is who serves the debug port AND whether that process runs
   on this costume's profile folder (`custody/browser-identity`, sl-5fn5),
   never the recorded `:chrome-pid` alone, which can go stale (sl-7q7w). The
   profile directory — live credentials — is only deleted once the
   costume's browser is confirmed not-live. Only the costume's own browser
   is ever killed.

   - Refused while a live run wears it (`:costume/worn-by-another`), force
     or not.
   - Browser dead: deletes the costume directory, kills nothing.
   - The port held by another process (the OS reused it): refused with
     `:costume/port-held-by-another` unless forced (sl-7zno); forced, deletes
     the directory, kills nothing, and says who holds the port
     (`:port-held-by`).
   - The costume's browser live: refuses with `:costume/browser-live` unless
     `{:force true}`, reporting its pid. With force, kills that pid,
     re-verifies, then deletes; if it survives the kill, returns
     `:costume/destroy-failed` and keeps the profile.
   - A browser whose owner cannot be read (no lsof): refused unless forced;
     force kills the recorded pid only when it runs on this costume's
     profile, else `:costume/destroy-unverifiable`.
   - Metadata unreadable: browser death cannot be confirmed (no port), so
     refuses with `:costume/meta-unreadable` unless forced; force deletes the
     directory without killing anything.

   Options:
   - `:force` — override the live-browser / unreadable-meta refusals

   Returns:
   - Success: `{:status :destroyed :costume <name>}`, plus
     `:port-held-by {:port :pid}` when another process held the port
   - Refusal/error: `{:error {:type :costume/not-found | :costume/browser-live
                              | :costume/meta-unreadable | :costume/destroy-failed
                              | :costume/worn-by-another
                              | :costume/destroy-unverifiable ...}}`

   Examples:
   ```clojure
   (destroy-costume! :finance)
   ;; => {:error {:type :costume/browser-live ...}}   ; still running
   (destroy-costume! :finance {:force true})
   ;; => {:status :destroyed :costume :finance}
   ```"
  ([costume-name]
   (destroy-costume! costume-name {}))
  ([costume-name opts]
   (with-costume-name costume-name
     (let [force? (boolean (:force opts))]
       (if-not (wardrobe/costume-exists? costume-name)
         (not-found-error costume-name)
         (if-let [meta (wardrobe/load-costume-meta costume-name)]
           (destroy-with-meta! costume-name meta force?)
           ;; No readable meta — no port, so not-live cannot be confirmed.
           (if force?
             (delete-and-report! costume-name)
             (meta-unreadable-error costume-name))))))))

;; -----------------------------------------------------------------------------
;; Listing
;; -----------------------------------------------------------------------------

(defn- costume-status
  "Check the status of a single costume."
  [costume-name]
  (let [meta (wardrobe/load-costume-meta costume-name)]
    (if-not meta
      {:name costume-name
       :status :unknown
       :meta nil}
      (let [{:keys [debug-port chrome-pid]} meta
            ;; sl-5fn5: alive means THIS costume's browser serves the port
            ;; (or one answers and its owner cannot be read: no lsof). A
            ;; process that took the port after the costume closed is not it.
            ident (custody/browser-identity meta)
            alive? (contains? #{:ours :unknown} (:status ident))
            holder (custody/live-holder costume-name)]
        (cond-> {:name costume-name
                 :status (if alive? :alive :dead)
                 :port debug-port
                 :pid (if (= :ours (:status ident)) (:pid ident) chrome-pid)
                 :meta meta}
          ;; sl-3j7c: custody made visible — who opened the running browser
          ;; (as recorded) and who wears it now.
          (and (= :ours (:status ident)) (:open-for meta))
          (assoc :open-for (:open-for meta))
          (= :stranger (:status ident))
          (assoc :port-held-by {:port debug-port :pid (:pid ident)})
          holder
          (assoc :worn-by holder))))))

;; with-gen so spec-health can exercise the specs (predicate-only specs have
;; no built-in generator).
(s/def ::iso-instant
  (s/with-gen (s/and string?
                     #(try (Instant/parse %) true
                           (catch DateTimeParseException _ false)))
    #(gen/elements ["2026-07-25T10:00:00Z" "2026-07-28T09:59:01.123456Z"])))
(s/def ::instant
  (s/with-gen #(instance? Instant %)
    #(gen/fmap (fn [s] (Instant/parse s))
               (gen/elements ["2026-07-28T10:00:00Z" "2026-01-01T00:00:00Z"]))))

(defn age-label
  "Coarsest-unit age of an ISO-8601 instant string relative to `now` (an
   Instant): \"<1m\", \"12m\", \"5h\", \"3d\" — days uncapped (\"45d\").
   nil for nil or unparseable input (the CLI renders that as \"-\"); a
   timestamp at-or-after `now` (clock skew) reads \"<1m\". Pure: `now` is
   an argument so tests inject a literal clock."
  [iso-instant now]
  (when iso-instant
    (when-let [then (try (Instant/parse iso-instant)
                         (catch DateTimeParseException _ nil))]
      (let [minutes (.toMinutes (Duration/between ^Instant then ^Instant now))]
        (cond
          (< minutes 1) "<1m"
          (< minutes 60) (str minutes "m")
          (< minutes 1440) (str (quot minutes 60) "h")
          :else (str (quot minutes 1440) "d"))))))

(s/fdef age-label
  :args (s/cat :iso-instant (s/nilable string?) :now ::instant)
  :ret (s/nilable string?))

(defn list-costumes
  "List all costumes with their status.

   Returns a vector of costume info maps:
   ```clojure
   [{:name \"finance\"
     :status :alive      ; or :dead, :unknown
     :port 51234
     :pid 12345
     :meta {...}}]
   ```

   Examples:
   ```clojure
   (list-costumes)
   ;; => [{:name \"finance\" :status :alive :port 51234 ...}
   ;;     {:name \"work\" :status :dead :port 51235 ...}]
   ```"
  []
  (let [costumes (wardrobe/list-costumes)]
    (mapv costume-status costumes)))
