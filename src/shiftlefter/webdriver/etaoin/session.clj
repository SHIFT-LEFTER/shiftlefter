(ns shiftlefter.webdriver.etaoin.session
  "Etaoin session management helpers.

   Provides attach/detach/close semantics for WebDriver sessions,
   enabling long-lived 'browser surfaces' and REPL workflows.

   ## Pure Functions (no HTTP)
   - `make-driver` — construct driver map from webdriver-url
   - `attach` — set session-id on driver
   - `detach` — remove session-id from driver

   ## Side-Effecting Functions (WebDriver HTTP)
   - `create-session!` — create new session, returns EtaoinBrowser
   - `connect-to-existing!` — connect to already-running Chrome via debuggerAddress
   - `close-session!` — delete session remotely
   - `probe-session!` — check if session is alive
   - `ensure-session!` — use existing if alive, else create new

   ## Error Types
   - `:webdriver/session-dead` — session no longer exists
   - `:webdriver/attach-failed` — attach operation failed
   - `:webdriver/close-failed` — close operation failed
   - `:webdriver/create-failed` — session creation failed
   - `:webdriver/connect-failed` — connection to existing Chrome failed"
  (:require [clojure.string :as str]
            [etaoin.api :as eta]
            [shiftlefter.webdriver.etaoin.browser :as browser]))

;; -----------------------------------------------------------------------------
;; Ending a session without leaving its profile behind (sl-hvi0)
;;
;; ChromeDriver makes a temporary browser profile for each session and
;; removes it when the session ends — but it finishes removing it a few tens
;; of milliseconds AFTER it answers the session delete (measured: 23 to 30
;; ms). Etaoin's `quit` deletes the session and kills the ChromeDriver
;; process tree the moment the answer arrives, so every clean close lost
;; that race and left the profile in the system temp directory: one per
;; browser session, 8 MB and up, until a disk filled. `quit!` below is
;; `eta/quit` with the one missing step: let ChromeDriver finish first.
;; -----------------------------------------------------------------------------

(def ^:dynamic *profile-wait-ms*
  "How long `quit!` waits for ChromeDriver to remove a session's profile
   directory before stopping it anyway. Fixed (no config key): the measured
   need is tens of milliseconds, and expiry is reported, never an error."
  5000)

(def ^:private profile-poll-ms 10)

(def ^:private fallback-grace-ms
  "The pause used when the profile directory could not be read from the
   process tree (see `quit!`)."
  250)

(defn- driver-process-handle
  "The java ProcessHandle of the ChromeDriver process etaoin started for
   this driver, or nil (no process: we did not start it)."
  ^java.lang.ProcessHandle [eta-driver]
  (when-let [p (:process eta-driver)]
    (let [proc (or (:proc p) p)]
      (when (instance? Process proc)
        (.toHandle ^Process proc)))))

(defn- browser-handles
  "The processes BELOW the ChromeDriver we started, right now. Nothing
   outside that process's own descendants is ever looked at."
  [eta-driver]
  (if-let [h (driver-process-handle eta-driver)]
    (vec (iterator-seq (.iterator (.descendants h))))
    []))

(defn- temp-profile-name?
  "True for a directory NAME ChromeDriver gives a temporary profile it made
   itself (and will remove): `org.chromium.Chromium.scoped_dir.XXXXXX` on
   macOS, `.org.chromium.Chromium.XXXXXX` on Linux, `scoped_dirN_N` on
   Windows. A profile directory the project chose (`--user-data-dir` through
   :adapter-opts) is not ChromeDriver's to remove and is never waited for."
  [dir]
  (boolean (re-find #"(?:^\.?org\.chromium\.Chromium\.|scoped_dir)"
                    (.getName (java.io.File. (str dir))))))

(defn- user-data-dir-arg [^java.lang.ProcessHandle h]
  (let [info (.info h)
        args (or (some-> (.orElse (.arguments info) nil) seq)
                 (some-> (.orElse (.commandLine info) nil) (str/split #"\s+")))]
    (some #(when (str/starts-with? % "--user-data-dir=")
             (subs % (count "--user-data-dir=")))
          args)))

(defn profile-dir-of
  "The temporary profile directory of this driver's session, read from OUR
   OWN process tree: the browser ChromeDriver launched carries
   `--user-data-dir=<directory>` on its command line. Returns the path, or
   nil when we did not start this ChromeDriver, no browser process is under
   it, its arguments cannot be read, or the directory is not one of
   ChromeDriver's own temporary profiles. Read while the browser is alive
   (the adapter does it right after the session is created)."
  [eta-driver]
  (let [dir (some user-data-dir-arg (browser-handles eta-driver))]
    (when (and dir (temp-profile-name? dir))
      dir)))

(defn- await-gone!
  "Wait until `dir` no longer exists, at most *profile-wait-ms*. → true when
   gone, false on expiry."
  [dir]
  (let [deadline (+ (System/nanoTime) (* 1000000 (long *profile-wait-ms*)))
        f (java.io.File. (str dir))]
    (loop []
      (cond (not (.exists f)) true
            (>= (System/nanoTime) deadline) false
            :else (do (Thread/sleep (long profile-poll-ms)) (recur))))))

(defn- await-exited!
  "Wait until every handle has exited, at most *profile-wait-ms*."
  [handles]
  (let [deadline (+ (System/nanoTime) (* 1000000 (long *profile-wait-ms*)))]
    (loop []
      (when (and (some #(.isAlive ^java.lang.ProcessHandle %) handles)
                 (< (System/nanoTime) deadline))
        (Thread/sleep (long profile-poll-ms))
        (recur)))))

(defn quit!
  "End a raw etaoin driver's session and, if etaoin started its ChromeDriver,
   stop that process — WITHOUT leaving the session's profile directory
   behind (sl-hvi0). Use this wherever `eta/quit` would be used.

   For a ChromeDriver WE started (the driver map holds its `:process`):
   1. the session is deleted (`eta/disconnect-driver`);
   2. we wait until the session's temporary profile directory is gone, at
      most `*profile-wait-ms*` (5 s; ChromeDriver needs tens of
      milliseconds). The directory is `profile-dir` when the caller recorded
      it at session start (opts), else `profile-dir-of` now;
   3. ChromeDriver is stopped. This is in a `finally`: a session delete that
      throws still stops the process, as `eta/quit` does (and then there is
      no wait — the session did not end cleanly, nothing is being removed).
   If the wait expires, ONE line on stderr names the directory left behind,
   and the quit still succeeds: a slow machine must not fail a run.

   When the directory is not known but browser processes were under our
   ChromeDriver (their arguments could not be read): we wait for those
   processes to exit, then a fixed 250 ms, then stop. Best effort; the
   directory cannot be checked, so nothing is reported.

   For a ChromeDriver we did NOT start (a `:webdriver-url` session, or one
   attached to a running Chrome): nothing changes. We never stopped that
   process, so it finishes its own clean-up; there is no wait.

   Throws what the session delete throws, after the stop."
  ([eta-driver] (quit! eta-driver nil))
  ([eta-driver {:keys [profile-dir]}]
   (if-not (:process eta-driver)
     (eta/quit eta-driver)
     (let [handles (browser-handles eta-driver)
           dir (or profile-dir (profile-dir-of eta-driver))]
       (try
         (eta/disconnect-driver eta-driver)
         (cond
           dir
           (when-not (await-gone! dir)
             (binding [*out* *err*]
               (println (str "ShiftLefter: ChromeDriver did not remove its profile directory "
                             dir " within " *profile-wait-ms*
                             " ms of the session ending; it is left behind."))))

           (seq handles)
           (do (await-exited! handles)
               (Thread/sleep (long fallback-grace-ms))))
         (finally
           (eta/stop-driver eta-driver)))))))

;; -----------------------------------------------------------------------------
;; Pure Functions
;; -----------------------------------------------------------------------------

(defn make-driver
  "Construct a driver map from a webdriver URL.

   The driver map is compatible with Etaoin but not yet connected to a session.

   Options:
   - :capabilities — browser capabilities map (optional)
   - :headless — if true, run headless (default: false, i.e., headed)"
  ([webdriver-url]
   (make-driver webdriver-url {}))
  ([webdriver-url opts]
   (let [headless? (get opts :headless false)
         caps (merge (get opts :capabilities {})
                     (when headless?
                       {:chromeOptions {:args ["--headless"]}}))]
     {:webdriver-url webdriver-url
      :capabilities caps
      :type :chrome})))

(defn attach
  "Attach an existing session ID to a driver (pure operation).

   Returns the driver with :session set. Does not verify the session exists."
  [driver session-id]
  (assoc driver :session session-id))

(defn detach
  "Detach session from driver (pure operation).

   Returns the driver with :session removed. Does NOT close the remote session."
  [driver]
  (dissoc driver :session))

(defn attached?
  "Returns true if driver has a session attached."
  [driver]
  (some? (:session driver)))

;; -----------------------------------------------------------------------------
;; Side-Effecting Functions
;; -----------------------------------------------------------------------------

(defn create-session!
  "Create a new WebDriver session.

   Returns {:ok driver' :browser EtaoinBrowser :etaoin-driver raw-driver}
   or {:error {...}}.

   The :browser key contains an EtaoinBrowser implementing IBrowser protocol,
   ready for use with browser stepdefs.

   The driver must have :webdriver-url set (via make-driver)."
  [driver]
  (try
    (let [;; Etaoin expects specific keys for connection
          host-port (when-let [url (:webdriver-url driver)]
                      (let [[_ host port] (re-matches #"https?://([^:]+):(\d+).*" url)]
                        {:host host :port (parse-long port)}))
          ;; Determine headless from capabilities - check if --headless arg present
          headless? (some #(= "--headless" %)
                          (get-in driver [:capabilities :chromeOptions :args] []))
          opts (merge {:type (:type driver :chrome)
                       :headless headless?}
                      host-port)
          ;; Create session via Etaoin
          eta-driver (eta/chrome opts)
          session-id (:session eta-driver)
          ;; Create EtaoinBrowser for protocol operations
          etaoin-browser (browser/make-etaoin-browser eta-driver)]
      {:ok (attach driver session-id)
       :browser etaoin-browser
       :etaoin-driver eta-driver})
    (catch Exception e
      {:error {:type :webdriver/create-failed
               :message (ex-message e)
               :data {:driver driver}}})))

;; -----------------------------------------------------------------------------
;; Connect to Existing Chrome
;; -----------------------------------------------------------------------------

(defn build-debugger-capabilities
  "Build Chrome capabilities for connecting via debuggerAddress.

   Options:
   - :port — Chrome debug port (required)

   Returns capabilities map suitable for Etaoin."
  [{:keys [port]}]
  (let [debugger-address (str "127.0.0.1:" port)]
    {:goog:chromeOptions {:debuggerAddress debugger-address}}))

(defn connect-to-existing!
  "Connect to an already-running Chrome via debuggerAddress.

   This creates a WebDriver session that attaches to Chrome running with
   `--remote-debugging-port=<port>`. Does NOT launch Chrome — assumes
   it's already running (e.g., via `chrome/launch!`).

   Options:
   - :port — Chrome debug port (required)
   - :path-driver — explicit ChromeDriver binary path (optional). When provided,
     Etaoin uses it instead of a PATH-resolved chromedriver. Low-level passthrough;
     callers resolve the path (e.g. via config.user/resolve-chromedriver-path).

   Returns:
   - Success: {:ok driver :browser EtaoinBrowser :etaoin-driver raw-driver}
   - Error: {:error {:type :webdriver/connect-failed ...}}

   Examples:
   ```clojure
   ;; Chrome already running on port 51234
   (connect-to-existing! {:port 51234})
   ;; => {:ok {...} :browser #EtaoinBrowser{...} :etaoin-driver {...}}
   ```"
  [{:keys [port path-driver] :as opts}]
  (try
    (let [capabilities (build-debugger-capabilities opts)
          ;; Etaoin chrome with capabilities - it will connect via debuggerAddress.
          ;; Thread :path-driver so attach uses the configured chromedriver, not PATH.
          eta-driver (eta/chrome (cond-> {:capabilities capabilities}
                                   path-driver (assoc :path-driver path-driver)))
          session-id (:session eta-driver)
          ;; Build our driver map
          driver {:type :chrome
                  :session session-id
                  :debug-port port
                  :connected-via :debugger-address}
          ;; Create EtaoinBrowser for protocol operations. An attach to a
          ;; running Chrome cannot know its frame (sl-scrc, C1).
          etaoin-browser (browser/make-etaoin-browser eta-driver {:frame-unknown? true})]
      {:ok driver
       :browser etaoin-browser
       :etaoin-driver eta-driver})
    (catch Exception e
      {:error {:type :webdriver/connect-failed
               :message (str "Failed to connect to Chrome on port " port ": " (ex-message e))
               :data {:port port}}})))

(defn quit-driver!
  "Quit a RAW etaoin driver: delete its WebDriver session and kill the
   chromedriver process etaoin spawned for it (sl-34fu).

   Takes the `:etaoin-driver` value `create-session!`/`connect-to-existing!`
   return — the map holding the spawned `:process` — NOT this ns's own
   driver maps (those go through `close-session!`). `quit!` stops
   the process in a `finally`, so the process dies even when the session
   delete throws (and waits for ChromeDriver to remove the session's
   profile directory first, sl-hvi0); quitting an already-dead driver is therefore a safe
   no-op. For a session attached to an existing Chrome via
   debuggerAddress, chromedriver does not close the browser on session
   delete — the attached Chrome survives (the costume-reap requirement).

   Never throws. Returns {:ok :quit} | {:error {:type
   :webdriver/quit-failed ...}} (the error is diagnostic only: by the
   time `eta/quit` throws, the process kill has already run)."
  [eta-driver]
  (if-not eta-driver
    {:ok :quit}
    (try
      (quit! eta-driver)
      {:ok :quit}
      (catch Throwable t
        {:error {:type :webdriver/quit-failed
                 :message (ex-message t)}}))))

(defn close-session!
  "Close/delete the remote WebDriver session.

   Returns {:ok driver'} with session detached, or {:error {...}}."
  [driver]
  (if-not (attached? driver)
    {:ok driver}
    (try
      ;; Build minimal Etaoin driver structure for quit
      (let [url (:webdriver-url driver)
            [_ host port] (re-matches #"https?://([^:]+):(\d+).*" url)
            eta-driver {:host host
                        :port (parse-long port)
                        :session (:session driver)
                        :type (:type driver :chrome)}]
        (eta/quit eta-driver)
        {:ok (detach driver)})
      (catch Exception e
        {:error {:type :webdriver/close-failed
                 :message (ex-message e)
                 :data {:driver driver
                        :session (:session driver)}}}))))

(defn probe-session!
  "Check if the session is still alive.

   Returns {:ok :alive} if session responds, or {:error {:type :webdriver/session-dead ...}}."
  [driver]
  (if-not (attached? driver)
    {:error {:type :webdriver/session-dead
             :message "No session attached"
             :data {:driver driver}}}
    (try
      (let [url (:webdriver-url driver)
            [_ host port] (re-matches #"https?://([^:]+):(\d+).*" url)
            eta-driver {:host host
                        :port (parse-long port)
                        :session (:session driver)
                        :type (:type driver :chrome)}]
        ;; Try to get current URL — simple operation to verify session
        (eta/get-url eta-driver)
        {:ok :alive})
      (catch Exception e
        {:error {:type :webdriver/session-dead
                 :message (str "Session probe failed: " (ex-message e))
                 :data {:driver driver
                        :session (:session driver)}}}))))

(defn ensure-session!
  "Ensure driver has a valid session.

   If driver has a session attached and it's alive, returns {:ok driver}.
   If session is dead or not attached, creates a new session.

   Returns {:ok driver'} or {:error {...}}."
  [driver]
  (if (attached? driver)
    ;; Check if existing session is alive
    (let [probe-result (probe-session! driver)]
      (if (:ok probe-result)
        {:ok driver}
        ;; Session dead, create new one
        (create-session! (detach driver))))
    ;; No session, create one
    (create-session! driver)))
