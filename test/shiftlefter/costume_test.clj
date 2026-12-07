(ns shiftlefter.costume-test
  (:require [clojure.test :refer [deftest is testing use-fixtures]]
            [clojure.spec.alpha :as s]
            [clojure.string :as str]
            [clojure.tools.cli]
            [shiftlefter.config :as config]
            [shiftlefter.core]
            [shiftlefter.svo.glossary :as glossary]
            [shiftlefter.costume :as costume]
            [shiftlefter.costume.names :as names]
            [shiftlefter.costume.wardrobe :as wardrobe]
            [shiftlefter.costume.browser :as cbrowser]
            [shiftlefter.costume.custody :as custody]
            [shiftlefter.browser.chrome :as chrome]
            [shiftlefter.config.user :as user-config]
            [shiftlefter.webdriver.etaoin.session :as session]
            [babashka.fs :as fs]))

;; -----------------------------------------------------------------------------
;; Test Fixtures
;; -----------------------------------------------------------------------------

(def ^:dynamic *test-wardrobe* nil)

(defn with-temp-wardrobe
  "Fixture that redirects the wardrobe root to a temp directory outside the repo.

   Also stubs ensure-gitignored! to a no-op so the lifecycle tests never touch the
   repo's real .gitignore. The temp dir is outside the repo and untracked, so the
   git-tracked guard does not trip."
  [f]
  (let [temp-dir (str (fs/create-temp-dir {:prefix "sl-costume-test-"}))]
    (try
      (with-redefs [wardrobe/wardrobe-dir (constantly temp-dir)
                    wardrobe/ensure-gitignored! (constantly nil)
                    ;; sl-3j7c: a port owner the tests stub is "this
                    ;; costume's browser" (its command line names full-meta's
                    ;; profile), started at one fixed instant.
                    custody/process-command-line (fn [_] "chrome --user-data-dir=/tmp/test")
                    custody/process-started-at (fn [pid] (when pid "2026-11-19T00:00:00Z"))]
        (binding [*test-wardrobe* temp-dir]
          (f)))
      (finally
        (fs/delete-tree temp-dir)))))

(use-fixtures :each with-temp-wardrobe)

(def full-meta
  {:debug-port 51234
   :chrome-pid 12345
   :user-data-dir "/tmp/test"})

;; -----------------------------------------------------------------------------
;; Error Handling Tests (no Chrome needed)
;; -----------------------------------------------------------------------------

(deftest init-costume-already-exists-test
  (testing "init-costume! returns error if costume exists"
    ;; Create costume directory manually
    (wardrobe/ensure-dirs! :existing)
    (wardrobe/save-costume-meta! :existing full-meta)

    (let [result (costume/init-costume! :existing)]
      (is (:error result))
      (is (= :costume/already-exists (get-in result [:error :type]))))))

(deftest connect-costume-not-found-test
  (testing "connect-costume! returns error if costume not found"
    (let [result (costume/connect-costume! :nonexistent)
          searched (wardrobe/costume-dir :nonexistent)]
      (is (:error result))
      (is (= :costume/not-found (get-in result [:error :type])))
      ;; Loud misplacement: the searched wardrobe path is surfaced
      (is (= searched (get-in result [:error :data :searched-path])))
      (is (str/includes? (get-in result [:error :message]) searched)))))

(deftest destroy-costume-not-found-test
  (testing "destroy-costume! returns error if costume not found"
    (let [result (costume/destroy-costume! :nonexistent)
          searched (wardrobe/costume-dir :nonexistent)]
      (is (:error result))
      (is (= :costume/not-found (get-in result [:error :type])))
      (is (= searched (get-in result [:error :data :searched-path])))
      (is (str/includes? (get-in result [:error :message]) searched)))))

(deftest list-costumes-empty-test
  (testing "list-costumes returns empty vector when no costumes"
    (is (= [] (costume/list-costumes)))))

;; -----------------------------------------------------------------------------
;; Git Safety Rail Tests
;; -----------------------------------------------------------------------------

(deftest init-costume-refuses-git-tracked-test
  (testing "init-costume! refuses to operate on a git-tracked costume dir"
    (with-redefs [wardrobe/git-tracked? (constantly true)]
      (let [result (costume/init-costume! :tracked)]
        (is (:error result))
        (is (= :costume/git-tracked (get-in result [:error :type])))
        (is (re-find #"git-tracked" (get-in result [:error :message])))))))

(deftest connect-costume-refuses-git-tracked-test
  (testing "connect-costume! refuses to operate on a git-tracked costume dir"
    (with-redefs [wardrobe/git-tracked? (constantly true)]
      (let [result (costume/connect-costume! :tracked)]
        (is (:error result))
        (is (= :costume/git-tracked (get-in result [:error :type])))))))

;; -----------------------------------------------------------------------------
;; Mocked Integration Tests
;; -----------------------------------------------------------------------------

(deftest init-costume-port-allocation-failure-test
  (testing "init-costume! returns error on port allocation failure"
    (with-redefs [chrome/allocate-port (constantly {:errors [{:type :persistent/no-port-available}]})]
      (let [result (costume/init-costume! :test-costume)]
        (is (:error result))
        (is (= :costume/init-failed (get-in result [:error :type])))))))

(deftest init-costume-launch-failure-test
  (testing "init-costume! returns error on Chrome launch failure"
    (with-redefs [chrome/allocate-port (constantly 51234)
                  chrome/launch! (constantly {:errors [{:type :persistent/chrome-launch-failed}]})]
      (let [result (costume/init-costume! :test-costume)]
        (is (:error result))
        (is (= :costume/init-failed (get-in result [:error :type])))
        ;; Costume should be cleaned up
        (is (not (wardrobe/costume-exists? :test-costume)))))))

(deftest init-costume-success-test
  (testing "init-costume! launches Chrome WITHOUT attaching a WebDriver session"
    (let [connect-called (atom false)]
      (with-redefs [chrome/allocate-port (constantly 51234)
                    chrome/launch! (constantly {:pid 12345 :port 51234 :process nil})
                    session/connect-to-existing! (fn [_]
                                                   (reset! connect-called true)
                                                   {:ok {} :browser {:type :fake}})]
        (let [result (costume/init-costume! :test-costume)]
          (is (= :launched (:status result)))
          (is (= :test-costume (:costume result)))
          (is (= 51234 (:port result)))
          (is (= 12345 (:pid result)))
          ;; Launch-only: no browser handed back, no session spawned at init
          (is (not (contains? result :browser)) "init must not return a :browser")
          (is (false? @connect-called) "init must not attach a WebDriver session")
          ;; Costume should exist with metadata
          (is (wardrobe/costume-exists? :test-costume))
          (let [meta (wardrobe/load-costume-meta :test-costume)]
            (is (= 51234 (:debug-port meta)))
            (is (= 12345 (:chrome-pid meta)))))))))

(deftest connect-costume-chrome-alive-test
  (testing "connect-costume! connects to alive Chrome"
    ;; Setup: create costume with metadata
    (wardrobe/ensure-dirs! :alive-costume)
    (wardrobe/save-costume-meta! :alive-costume
                                 {:debug-port 51234
                                  :chrome-pid 12345
                                  :user-data-dir "/tmp/test"})
    (let [fake-browser {:type :fake}]
      (with-redefs [chrome/probe-cdp (constantly {:status :alive})
                    chrome/port-listener-pids (constantly [])
                    session/connect-to-existing! (constantly {:ok {} :browser fake-browser})]
        (let [result (costume/connect-costume! :alive-costume)]
          (is (= :connected (:status result)))
          (is (= :alive-costume (:costume result)))
          (is (= 51234 (:port result)))
          ;; Port owner unresolvable — recorded pid is kept (sl-7q7w)
          (is (= 12345 (:pid result)))
          ;; Browser is wrapped in CostumeBrowser
          (is (instance? shiftlefter.costume.browser.CostumeBrowser (:browser result)))
          (is (= fake-browser (cbrowser/underlying-browser (:browser result)))))))))

(deftest connect-costume-attach-refreshes-stale-pid-test
  (testing "connect-costume! attach branch refreshes :chrome-pid from the port owner (sl-7q7w)"
    (wardrobe/ensure-dirs! :stale-pid)
    (wardrobe/save-costume-meta! :stale-pid
                                 {:debug-port 51235
                                  :chrome-pid 21574
                                  :user-data-dir "/tmp/test"})
    (with-redefs [chrome/probe-cdp (constantly {:status :alive})
                  chrome/port-listener-pids (constantly [30906])
                  session/connect-to-existing! (constantly {:ok {} :browser {:type :fake}})]
      (let [result (costume/connect-costume! :stale-pid)]
        (is (= :connected (:status result)))
        (is (= 30906 (:pid result)) "returned pid is the port's actual owner")
        (is (= 30906 (:chrome-pid (wardrobe/load-costume-meta :stale-pid)))
            "refreshed pid is persisted to browser-meta.edn")))))

(deftest connect-costume-chrome-dead-relaunch-test
  (testing "connect-costume! relaunches dead Chrome"
    ;; Setup: create costume with metadata
    (wardrobe/ensure-dirs! :dead-costume)
    (wardrobe/save-costume-meta! :dead-costume
                                 {:debug-port 51234
                                  :chrome-pid 99999
                                  :user-data-dir "/tmp/test"})
    (let [fake-browser {:type :fake}]
      (with-redefs [chrome/probe-cdp (constantly {:status :dead})
                    chrome/launch! (constantly {:pid 55555 :port 51234 :process nil})
                    session/connect-to-existing! (constantly {:ok {} :browser fake-browser})]
        (let [result (costume/connect-costume! :dead-costume)]
          (is (= :connected (:status result)))
          (is (= :dead-costume (:costume result)))
          (is (= 55555 (:pid result)) "PID should be updated")
          ;; Browser is wrapped in CostumeBrowser
          (is (instance? shiftlefter.costume.browser.CostumeBrowser (:browser result)))
          (is (= fake-browser (cbrowser/underlying-browser (:browser result))))
          ;; Metadata should be updated with new PID
          (let [meta (wardrobe/load-costume-meta :dead-costume)]
            (is (= 55555 (:chrome-pid meta)))))))))

;; -----------------------------------------------------------------------------
;; Destroy: port-ownership verification (sl-7q7w)
;; -----------------------------------------------------------------------------

(deftest destroy-costume-dead-browser-test
  (testing "destroy-costume! deletes a dead costume WITHOUT killing the recorded pid"
    ;; The recorded pid may have been reused by an unrelated process — when
    ;; nothing serves the port, no kill is attempted at all.
    (wardrobe/ensure-dirs! :doomed)
    (wardrobe/save-costume-meta! :doomed full-meta)

    (let [killed-pids (atom [])]
      (with-redefs [chrome/port-listener-pids (constantly [])
                    chrome/probe-cdp (constantly {:status :dead})
                    chrome/kill-by-pid! (fn [pid]
                                          (swap! killed-pids conj pid)
                                          {:killed true :pid pid})]
        (let [result (costume/destroy-costume! :doomed)]
          (is (= :destroyed (:status result)))
          (is (= :doomed (:costume result)))
          (is (= [] @killed-pids) "dead path must not kill the recorded pid")
          (is (not (wardrobe/costume-exists? :doomed))))))))

(deftest destroy-costume-refuses-live-browser-test
  (testing "destroy-costume! refuses while the browser is live, reporting the real pid"
    (wardrobe/ensure-dirs! :live)
    (wardrobe/save-costume-meta! :live
                                 {:debug-port 51235
                                  :chrome-pid 21574
                                  :user-data-dir "/tmp/test"})
    (let [killed-pids (atom [])]
      (with-redefs [chrome/port-listener-pids (constantly [30906])
                    chrome/probe-cdp (constantly {:status :alive})
                    chrome/kill-by-pid! (fn [pid]
                                          (swap! killed-pids conj pid)
                                          {:killed true :pid pid})]
        (let [result (costume/destroy-costume! :live)]
          (is (= :costume/browser-live (get-in result [:error :type])))
          (is (= 30906 (get-in result [:error :data :pid]))
              "reports the pid actually serving the port, not the recorded one")
          (is (= 21574 (get-in result [:error :data :recorded-pid])))
          (is (= 51235 (get-in result [:error :data :port])))
          (is (= [] @killed-pids) "refusal must not kill anything")
          (is (wardrobe/costume-exists? :live) "refusal must not delete the profile"))))))

(deftest destroy-costume-force-kills-port-owner-test
  (testing "destroy-costume! {:force true} kills the port owner, not the recorded pid"
    (wardrobe/ensure-dirs! :forced)
    (wardrobe/save-costume-meta! :forced
                                 {:debug-port 51235
                                  :chrome-pid 21574
                                  :user-data-dir "/tmp/test"})
    (let [killed-pids (atom [])
          live (atom true)]
      (with-redefs [chrome/port-listener-pids (fn [_] (if @live [30906] []))
                    chrome/probe-cdp (fn [& _] (if @live {:status :alive} {:status :dead}))
                    chrome/kill-by-pid! (fn [pid]
                                          (swap! killed-pids conj pid)
                                          (reset! live false)
                                          {:killed true :pid pid})]
        (let [result (costume/destroy-costume! :forced {:force true})]
          (is (= :destroyed (:status result)))
          (is (= [30906] @killed-pids) "kills the actual port owner, not 21574")
          (is (not (wardrobe/costume-exists? :forced))))))))

(deftest destroy-costume-force-kill-fails-test
  (testing "destroy-costume! keeps the profile when the browser survives a forced kill"
    (wardrobe/ensure-dirs! :survivor)
    (wardrobe/save-costume-meta! :survivor
                                 {:debug-port 51235
                                  :chrome-pid 21574
                                  :user-data-dir "/tmp/test"})
    (with-redefs [chrome/port-listener-pids (constantly [30906])
                  chrome/probe-cdp (constantly {:status :alive})
                  chrome/kill-by-pid! (constantly {:killed false :pid 30906 :reason :error})]
      (let [result (costume/destroy-costume! :survivor {:force true})]
        (is (= :costume/destroy-failed (get-in result [:error :type])))
        (is (wardrobe/costume-exists? :survivor)
            "profile must never be deleted under a still-live browser")))))

(deftest destroy-costume-meta-unreadable-test
  (testing "destroy-costume! refuses when browser-meta.edn is unreadable (no port to verify)"
    ;; Costume dir exists but the meta file is corrupt — liveness can't be
    ;; confirmed, so refusal without force; force deletes without killing.
    (wardrobe/ensure-dirs! :corrupt)
    (spit (str (fs/path *test-wardrobe* "corrupt" "browser-meta.edn")) "{:not-valid")
    (let [killed-pids (atom [])]
      (with-redefs [chrome/kill-by-pid! (fn [pid]
                                          (swap! killed-pids conj pid)
                                          {:killed true :pid pid})]
        (let [refused (costume/destroy-costume! :corrupt)]
          (is (= :costume/meta-unreadable (get-in refused [:error :type])))
          (is (wardrobe/costume-exists? :corrupt)))
        (let [forced (costume/destroy-costume! :corrupt {:force true})]
          (is (= :destroyed (:status forced)))
          (is (= [] @killed-pids) "nothing to kill without a port")
          (is (not (wardrobe/costume-exists? :corrupt))))))))

(deftest port-listener-pids-no-listener-test
  (testing "port-listener-pids returns [] when nothing listens on the port"
    ;; Real lsof against a port from the ephemeral range nothing binds in tests.
    (is (= [] (chrome/port-listener-pids 59999)))))

(deftest list-costumes-with-costumes-test
  (testing "list-costumes returns costume statuses"
    ;; Setup: create some costumes
    (wardrobe/ensure-dirs! :alpha)
    (wardrobe/save-costume-meta! :alpha (assoc full-meta :debug-port 51234 :chrome-pid 111))

    (wardrobe/ensure-dirs! :beta)
    (wardrobe/save-costume-meta! :beta (assoc full-meta :debug-port 51235 :chrome-pid 222))

    (with-redefs [chrome/probe-cdp (fn [port _]
                                     (if (= 51234 port)
                                       {:status :alive}
                                       {:status :dead}))]
      (let [result (costume/list-costumes)]
        (is (= 2 (count result)))
        (let [alpha (first (filter #(= "alpha" (:name %)) result))
              beta (first (filter #(= "beta" (:name %)) result))]
          (is (= :alive (:status alpha)))
          (is (= 51234 (:port alpha)))
          (is (= :dead (:status beta)))
          (is (= 51235 (:port beta)))
          ;; sl-cdrg: the save-time stamp rides :meta through list-costumes —
          ;; the plumbing the CLI age column depends on.
          (is (string? (get-in alpha [:meta :last-connected-at]))))))))

;; -----------------------------------------------------------------------------
;; Last-Connected Age (sl-cdrg — F8 posture 1: staleness made visible)
;; -----------------------------------------------------------------------------

(deftest age-label-test
  ;; Literal clock injected — no wall-clock reaches any pinned expectation.
  (let [now (java.time.Instant/parse "2026-07-28T10:00:00Z")]
    (testing "unit boundaries, coarsest unit only"
      (is (= "<1m" (costume/age-label "2026-07-28T09:59:01Z" now)))
      (is (= "1m"  (costume/age-label "2026-07-28T09:59:00Z" now)))
      (is (= "59m" (costume/age-label "2026-07-28T09:01:00Z" now)))
      (is (= "1h"  (costume/age-label "2026-07-28T09:00:00Z" now)))
      (is (= "23h" (costume/age-label "2026-07-27T11:00:00Z" now)))
      (is (= "1d"  (costume/age-label "2026-07-27T10:00:00Z" now)))
      (is (= "45d" (costume/age-label "2026-06-13T10:00:00Z" now))))
    (testing "sub-second precision as save-costume-meta! actually writes it"
      (is (= "3d" (costume/age-label "2026-07-25T09:59:59.123456Z" now))))
    (testing "clock skew (future stamp) reads <1m, not negative"
      (is (= "<1m" (costume/age-label "2026-07-28T10:05:00Z" now))))
    (testing "nil and unparseable fail open to nil"
      (is (nil? (costume/age-label nil now)))
      (is (nil? (costume/age-label "not-a-timestamp" now))))))

(deftest costume-list-cmd-age-column-test
  (testing "the CLI listing renders the connected column, and - without a stamp"
    (wardrobe/ensure-dirs! :stamped)
    (wardrobe/save-costume-meta! :stamped full-meta)
    ;; Bypass save-time stamping: a legacy/hand-written meta with no
    ;; :last-connected-at is valid per ::costume-meta and must render "-".
    (wardrobe/ensure-dirs! :bare)
    (spit (str (fs/path *test-wardrobe* "bare" "browser-meta.edn"))
          (pr-str full-meta))
    (with-redefs [chrome/probe-cdp (constantly {:status :dead})]
      (let [out (with-out-str (#'shiftlefter.core/costume-list-cmd))
            [bare-line stamped-line] (->> (str/split-lines out)
                                          (sort))]
        (is (str/includes? stamped-line "stamped"))
        ;; Fresh stamp, seconds old at most:
        (is (str/includes? stamped-line "connected <1m ago"))
        (is (str/includes? bare-line "bare"))
        (is (str/ends-with? bare-line "connected -"))))))

;; -----------------------------------------------------------------------------
;; ChromeDriver Threading Tests (sl-sq4)
;; -----------------------------------------------------------------------------

(deftest connect-costume-threads-chromedriver-test
  (testing "connect-costume! passes the resolved chromedriver into connect-to-existing!"
    (wardrobe/ensure-dirs! :driver-alive)
    (wardrobe/save-costume-meta! :driver-alive
                                 {:debug-port 51234
                                  :chrome-pid 12345
                                  :user-data-dir "/tmp/test"})
    (let [captured (atom nil)
          fake-browser {:type :fake}]
      (with-redefs [chrome/probe-cdp (constantly {:status :alive})
                    chrome/port-listener-pids (constantly [])
                    user-config/resolve-chromedriver-path (constantly "/cfg/chromedriver")
                    session/connect-to-existing! (fn [opts]
                                                   (reset! captured opts)
                                                   {:ok {} :browser fake-browser})]
        (costume/connect-costume! :driver-alive)
        (is (= "/cfg/chromedriver" (:path-driver @captured)))
        (is (= 51234 (:port @captured)))))))

;; -----------------------------------------------------------------------------
;; Kill-by-PID Tests
;; -----------------------------------------------------------------------------

(deftest kill-by-pid-not-running-test
  (testing "kill-by-pid! returns not-running for nonexistent PID"
    (let [result (chrome/kill-by-pid! 999999999)]
      (is (false? (:killed result)))
      (is (= :not-running (:reason result))))))

;; -----------------------------------------------------------------------------
;; Relaunch Tests (sl-2de7) — launch-only reopen of an existing costume
;; -----------------------------------------------------------------------------

(deftest relaunch-costume-not-found-test
  (testing "launch-costume! returns not-found for nonexistent costume"
    (let [result (costume/launch-costume! :no-such)]
      (is (= :costume/not-found (get-in result [:error :type]))))))

(deftest relaunch-costume-refuses-git-tracked-test
  (testing "launch-costume! refuses a git-tracked costume dir"
    (with-redefs [wardrobe/git-tracked? (constantly true)]
      (let [result (costume/launch-costume! :tracked)]
        (is (= :costume/git-tracked (get-in result [:error :type])))))))

(deftest relaunch-costume-chrome-alive-test
  (testing "alive Chrome: idempotent :already-running, no launch, pid refreshed (sl-7q7w)"
    (wardrobe/ensure-dirs! :rl-alive)
    (wardrobe/save-costume-meta! :rl-alive full-meta)
    (let [launched (atom false)
          windowed (atom false)]
      (with-redefs [chrome/probe-cdp (constantly {:status :alive})
                    chrome/port-listener-pids (constantly [30906])
                    chrome/ensure-window! (fn [_] (reset! windowed true))
                    chrome/launch! (fn [_] (reset! launched true) {:pid 1 :port 1})]
        (let [result (costume/launch-costume! :rl-alive)]
          (is (= :already-running (:status result)))
          (is (= 51234 (:port result)))
          (is (= 30906 (:pid result)) "pid is the port's actual owner")
          (is (= 30906 (:chrome-pid (wardrobe/load-costume-meta :rl-alive)))
              "refreshed pid persisted")
          (is (true? @windowed) "human gets a window")
          (is (false? @launched) "no Chrome launch on the alive path"))))))

(deftest relaunch-costume-chrome-dead-test
  (testing "dead Chrome: relaunches against the persisted profile, records new pid"
    (wardrobe/ensure-dirs! :rl-dead)
    (wardrobe/save-costume-meta! :rl-dead full-meta)
    (let [launch-args (atom nil)]
      (with-redefs [chrome/probe-cdp (constantly {:status :dead})
                    chrome/ensure-window! (constantly nil)
                    chrome/launch! (fn [opts]
                                     (reset! launch-args opts)
                                     {:pid 77777 :port 51234 :process nil})]
        (let [result (costume/launch-costume! :rl-dead)]
          (is (= :launched (:status result)))
          (is (= 77777 (:pid result)))
          (is (= 51234 (:port @launch-args)) "launches on the recorded debug port")
          (is (= "/tmp/test" (:user-data-dir @launch-args)) "against the persisted profile")
          (is (= 77777 (:chrome-pid (wardrobe/load-costume-meta :rl-dead)))
              "new pid persisted — same save shape as connect's relaunch"))))))

(deftest relaunch-costume-launch-failure-test
  (testing "launch failure: :costume/relaunch-failed, meta unchanged"
    (wardrobe/ensure-dirs! :rl-fail)
    (wardrobe/save-costume-meta! :rl-fail full-meta)
    (with-redefs [chrome/probe-cdp (constantly {:status :dead})
                  chrome/launch! (constantly {:errors [{:type :persistent/launch-failed}]})]
      (let [result (costume/launch-costume! :rl-fail)]
        (is (= :costume/relaunch-failed (get-in result [:error :type])))
        (is (= 12345 (:chrome-pid (wardrobe/load-costume-meta :rl-fail)))
            "meta untouched on failure")))))

(deftest relaunch-costume-registry-untouched-test
  (testing "relaunch never touches the driver registry (launch-only, sl-34fu)"
    (wardrobe/ensure-dirs! :rl-reg)
    (wardrobe/save-costume-meta! :rl-reg full-meta)
    (let [registry-atom @#'costume/live-wearers
          stale {:adapter :etaoin :handle {:fake-driver :stale}
                 :release (fn [] (throw (ex-info "must not reap" {})))}]
      (swap! registry-atom assoc :rl-reg stale)
      (try
        (with-redefs [chrome/probe-cdp (constantly {:status :dead})
                      chrome/ensure-window! (constantly nil)
                      chrome/launch! (constantly {:pid 88888 :port 51234 :process nil})
                      session/quit-driver! (fn [_] (throw (ex-info "must not reap" {})))]
          (is (= :launched (:status (costume/launch-costume! :rl-reg))))
          (is (identical? stale (get @registry-atom :rl-reg))
              "stale driver left for the next connect's adopt"))
        (finally
          (swap! registry-atom dissoc :rl-reg))))))

;; -----------------------------------------------------------------------------
;; Driver Ownership Tests (sl-34fu)
;;
;; The registry is a defonce atom — each test resets it so one JVM's test
;; order can't leak state between them. quit-driver! is captured, never
;; really called: these are fake driver maps.
;; -----------------------------------------------------------------------------

(def ^:private live-drivers-atom @#'costume/live-wearers)

(defn- reset-live-drivers! []
  (reset! live-drivers-atom {}))

(defn- alive-connect-stubs
  "with-redefs map fragment for a Chrome-alive connect whose spawned raw
   driver is served from `drivers` (an atom holding a vector; each connect
   pops the head), with reaps captured into `reaped`."
  [drivers reaped]
  {#'chrome/probe-cdp (constantly {:status :alive})
   #'chrome/port-listener-pids (constantly [])
   #'session/connect-to-existing!
   (fn [_]
     (let [[d & more] @drivers]
       (reset! drivers (vec more))
       {:ok {} :browser {:type :fake} :etaoin-driver d}))
   #'session/quit-driver!
   (fn [d] (swap! reaped conj d) {:ok :quit})})

(deftest connect-twice-reaps-replaced-driver-test
  (testing "a second connect-costume! reaps the first connect's driver (sl-34fu)"
    (reset-live-drivers!)
    (wardrobe/ensure-dirs! :reap-a)
    (wardrobe/save-costume-meta! :reap-a full-meta)
    (let [d1 {:fake-driver 1}
          d2 {:fake-driver 2}
          drivers (atom [d1 d2])
          reaped (atom [])]
      (with-redefs-fn (alive-connect-stubs drivers reaped)
        (fn []
          (is (= :connected (:status (costume/connect-costume! :reap-a))))
          (is (= [] @reaped) "first connect has nothing to reap")
          (is (= d1 (:handle (get @live-drivers-atom :reap-a))) "first driver adopted")
          (is (= :connected (:status (costume/connect-costume! :reap-a))))
          (is (= [d1] @reaped) "replaced driver reaped exactly once")
          (is (= d2 (:handle (get @live-drivers-atom :reap-a))) "new driver adopted, not reaped"))))))

(deftest failed-connect-keeps-prior-driver-test
  (testing "a FAILED re-connect neither reaps nor forgets the working prior driver"
    (reset-live-drivers!)
    (wardrobe/ensure-dirs! :reap-b)
    (wardrobe/save-costume-meta! :reap-b full-meta)
    (let [d1 {:fake-driver 1}
          drivers (atom [d1])
          reaped (atom [])]
      (with-redefs-fn (alive-connect-stubs drivers reaped)
        (fn []
          (is (= :connected (:status (costume/connect-costume! :reap-b))))))
      (with-redefs [chrome/probe-cdp (constantly {:status :alive})
                    chrome/port-listener-pids (constantly [])
                    session/connect-to-existing! (constantly {:error {:type :webdriver/connect-failed}})
                    session/quit-driver! (fn [d] (swap! reaped conj d) {:ok :quit})]
        (is (some? (:error (costume/connect-costume! :reap-b))))
        (is (= [] @reaped) "failed connect must not reap the prior")
        (is (= d1 (:handle (get @live-drivers-atom :reap-b))) "registry keeps the prior")))))

(deftest destroy-reaps-owned-driver-test
  (testing "destroy-costume! (browser dead) reaps and forgets the owned driver"
    (reset-live-drivers!)
    (wardrobe/ensure-dirs! :reap-c)
    (wardrobe/save-costume-meta! :reap-c full-meta)
    (let [d1 {:fake-driver 1}
          drivers (atom [d1])
          reaped (atom [])]
      (with-redefs-fn (alive-connect-stubs drivers reaped)
        (fn []
          (is (= :connected (:status (costume/connect-costume! :reap-c))))))
      (with-redefs [chrome/probe-cdp (constantly {:status :dead})
                    chrome/port-listener-pids (constantly [])
                    session/quit-driver! (fn [d] (swap! reaped conj d) {:ok :quit})]
        (is (= :destroyed (:status (costume/destroy-costume! :reap-c))))
        (is (= [d1] @reaped) "owned driver reaped on destroy")
        (is (not (contains? @live-drivers-atom :reap-c)) "registry forgets the costume")))))

(deftest destroy-failed-keeps-owned-driver-test
  (testing "a destroy that FAILS (browser survives the kill) keeps the driver handle"
    (reset-live-drivers!)
    (wardrobe/ensure-dirs! :reap-d)
    (wardrobe/save-costume-meta! :reap-d full-meta)
    (let [d1 {:fake-driver 1}
          drivers (atom [d1])
          reaped (atom [])]
      (with-redefs-fn (alive-connect-stubs drivers reaped)
        (fn []
          (is (= :connected (:status (costume/connect-costume! :reap-d))))))
      (with-redefs [chrome/probe-cdp (constantly {:status :alive})
                    chrome/port-listener-pids (constantly [11111])
                    chrome/kill-by-pid! (constantly {:killed true})
                    session/quit-driver! (fn [d] (swap! reaped conj d) {:ok :quit})]
        (is (= :costume/destroy-failed
               (get-in (costume/destroy-costume! :reap-d {:force true}) [:error :type])))
        (is (= [] @reaped) "no reap while the costume survives")
        (is (= d1 (:handle (get @live-drivers-atom :reap-d))) "registry keeps the handle")))))

(deftest reconnect-adopts-and-reaps-prior-test
  (testing "do-reconnect (the auto-reconnect path) adopts the new driver and reaps the prior"
    (reset-live-drivers!)
    (wardrobe/ensure-dirs! :reap-e)
    (wardrobe/save-costume-meta! :reap-e full-meta)
    (let [d1 {:fake-driver 1}
          d2 {:fake-driver 2}
          drivers (atom [d1 d2])
          reaped (atom [])]
      (with-redefs-fn (alive-connect-stubs drivers reaped)
        (fn []
          (is (= :connected (:status (costume/connect-costume! :reap-e))))
          (let [browser (#'costume/do-reconnect :reap-e)]
            (is (= {:type :fake} browser) "reconnect returns the raw browser")
            (is (= [d1] @reaped) "reconnect reaps the driver it replaces")
            (is (= d2 (:handle (get @live-drivers-atom :reap-e))) "reconnect's driver adopted")))))))

(deftest custody-snapshot-is-a-pure-read
  ;; sl-s35y (Warden W6 ruled): custody made visible. The snapshot reports
  ;; the registry without reaping or pinging — safe under `sl daemon status`.
  (reset-live-drivers!)
  (let [dead (let [p (.start (ProcessBuilder. ["true"]))] (.waitFor p) p)]
    (reset! live-drivers-atom {:zeta {:adapter :playwright :handle {:fake 1}}
                               :alpha {:adapter :etaoin :handle {:process dead}
                                       :alive? #(.isAlive dead)}})
    (is (= [{:costume :alpha :adapter :etaoin :driver-alive? false}
            {:costume :zeta :adapter :playwright :driver-alive? nil}]
           (costume/custody-snapshot))
        "sorted; dead process reported false; unknown shape reported nil")
    (is (= 2 (count @live-drivers-atom)) "pure read — nothing reaped or forgotten")
    (reset-live-drivers!))
  (is (= [] (costume/custody-snapshot)) "empty registry → empty vector"))

;; -----------------------------------------------------------------------------
;; The adapter seam (sl-3j7c, answers sl-bbqb)
;; -----------------------------------------------------------------------------

(deftest connect-costume-honours-the-interfaces-pinned-chromedriver-test
  ;; Warden P3-9 on sl-bbqb: the attach resolved ChromeDriver with EMPTY
  ;; options, so a project pinning one drove with the pin and attached with
  ;; the machine's binary. The real resolver, given the interface's options.
  (wardrobe/ensure-dirs! :pinned)
  (wardrobe/save-costume-meta! :pinned full-meta)
  (let [captured (atom nil)]
    (with-redefs [chrome/probe-cdp (constantly {:status :alive})
                  chrome/ensure-window! (constantly {:status :ok})
                  chrome/port-listener-pids (constantly [])
                  session/connect-to-existing! (fn [opts]
                                                 (reset! captured opts)
                                                 {:ok {} :browser {:type :fake}})]
      (is (= :connected (:status (costume/connect-costume!
                                  :pinned {:adapter :etaoin
                                           :config {:adapter-opts {:path-driver "/pin/chromedriver"}}}))))
      (is (= "/pin/chromedriver" (:path-driver @captured))))))

(defn- fake-attach-registry
  "A registry whose :fakeweb entry wears a costume through `attach-fn`."
  [attach-fn]
  {:fakeweb {:factory (fn [_] {:ok {}}) :cleanup (fn [_] {:ok :closed})
             :provides [] :costume-attach attach-fn}})

(deftest connect-costume-wears-through-the-interfaces-adapter-test
  (reset! @#'costume/live-wearers {})
  (wardrobe/ensure-dirs! :pw)
  (wardrobe/save-costume-meta! :pw full-meta)
  (let [seen (atom nil)
        released (atom 0)
        dead? (fn [ex _browser] (= "gone" (ex-message ex)))
        browser {:type :fake-playwright}
        registry (fake-attach-registry
                  (fn [config port]
                    (reset! seen [config port])
                    {:ok {:browser browser
                          :release #(swap! released inc)
                          :alive? (constantly true)
                          :dead-connection? dead?}}))]
    (with-redefs [chrome/probe-cdp (constantly {:status :alive})
                  chrome/ensure-window! (constantly {:status :ok})
                  chrome/port-listener-pids (constantly [])
                  session/connect-to-existing! (fn [_] (throw (ex-info "WebDriver must not be used" {})))]
      (let [r (costume/connect-costume! :pw {:adapter :fakeweb :config {:members :found} :registry registry})]
        (is (= :connected (:status r)))
        (is (= :fakeweb (:adapter r)))
        (is (= [{:members :found} 51234] @seen) "the adapter's attach got the interface config and the port")
        (is (= browser (cbrowser/underlying-browser (:browser r))))
        (is (identical? dead? (:dead-connection-fn (:browser r))) "the adapter's own lost-connection test rides the wrapper")
        (is (= [{:costume :pw :adapter :fakeweb :driver-alive? true}] (costume/custody-snapshot))))
      (testing "a second wear releases the first through the adapter's own :release"
        (costume/connect-costume! :pw {:adapter :fakeweb :registry (fake-attach-registry
                                                                     (fn [_ _] {:ok {:browser {:type :second} :release #(swap! released inc)}}))})
        (is (= 1 @released)))))
  (reset! @#'costume/live-wearers {}))

(deftest connect-costume-refuses-an-adapter-that-cannot-wear-one-test
  (wardrobe/ensure-dirs! :no-attach)
  (wardrobe/save-costume-meta! :no-attach full-meta)
  (with-redefs [chrome/probe-cdp (fn [_] (throw (ex-info "must not probe" {})))]
    (let [r (costume/connect-costume! :no-attach {:adapter :sms-mock})]
      (is (= :costume/connect-failed (get-in r [:error :type])))
      (is (str/includes? (get-in r [:error :message]) "cannot wear a costume")))))

(deftest both-browser-adapters-can-wear-a-costume-test
  (require 'shiftlefter.adapters.registry)
  (let [costume-attach (resolve 'shiftlefter.adapters.registry/costume-attach)]
    (is (fn? (costume-attach :etaoin)))
    (is (fn? (costume-attach :playwright)))
    (is (nil? (costume-attach :sms-mock)))))

;; -----------------------------------------------------------------------------
;; Custody, the refusal, the lock, launch and close (sl-3j7c, slice 3)
;; -----------------------------------------------------------------------------

(def ^:private started "2026-11-19T00:00:00Z")

(defn- hand-meta [via]
  (assoc full-meta :chrome-pid 4242 :chrome-started-at started
         :open-for {:by :hand :via via :at "2026-11-19T14:02:11Z"}))

(defn- alive-ours-stubs
  "The costume's own browser serves its port as pid 4242; the attach works."
  [attaches]
  {#'chrome/probe-cdp (constantly {:status :alive})
   #'chrome/ensure-window! (constantly {:status :ok})
   #'chrome/port-listener-pids (constantly [4242])
   #'session/connect-to-existing! (fn [_] (swap! attaches inc) {:ok {} :browser {:type :fake}})
   #'session/quit-driver! (constantly {:ok :quit})})

(deftest a-run-refuses-a-costume-open-by-hand-naming-the-flag-and-the-opener
  (wardrobe/ensure-dirs! :alice)
  (wardrobe/save-costume-meta! :alice (hand-meta "sl costume launch"))
  (let [attaches (atom 0)]
    (with-redefs-fn (alive-ours-stubs attaches)
      (fn []
        (custody/begin-run! "run-x" #{})
        (try
          (let [r (costume/connect-costume! :alice)
                msg (get-in r [:error :message])]
            (is (= :costume/open-by-hand (get-in r [:error :type])))
            (is (= "costume :alice is open by hand (sl costume launch, 2026-11-19T14:02:11Z), Chrome pid 4242; a run does not wear a costume a person may be using. Hand it over with `sl costume hand-over alice` (it stays open and logged in), close it with `sl costume close alice`, or rerun with --take-costume alice"
                   msg))
            (is (zero? @attaches) "nothing attached")
            (is (nil? (custody/read-lock :alice)) "no lock taken"))
          (finally (custody/end-run!)))))))

(defn- no-lsof-stubs
  "A browser answers on the costume's port, and no owner can be listed:
   lsof is missing (`port-listener-pids` gives nothing)."
  [attaches]
  {#'chrome/probe-cdp (constantly {:status :alive})
   #'chrome/ensure-window! (constantly {:status :ok})
   #'chrome/port-listener-pids (constantly [])
   #'session/connect-to-existing! (fn [_] (swap! attaches inc) {:ok {} :browser {:type :fake}})
   #'session/quit-driver! (constantly {:ok :quit})})

(deftest without-lsof-a-run-wears-the-costume-and-says-custody-did-not-check
  ;; sl-v4vr / sl-f42o (the Chair 11-20: fail open on wear, with a warning):
  ;; no lsof means the port's owner cannot be read, so the open-by-hand and
  ;; another-program checks cannot run — the run wears what answers, and says so
  (wardrobe/ensure-dirs! :alice)
  (wardrobe/save-costume-meta! :alice (hand-meta "sl costume launch"))
  (let [attaches (atom 0)
        err (java.io.StringWriter.)]
    (with-redefs-fn (no-lsof-stubs attaches)
      (fn []
        (custody/begin-run! "run-z" #{})
        (try
          (let [r (binding [*err* err] (costume/connect-costume! :alice))]
            (is (= :connected (:status r)) "fail open: worn, as ruled")
            (is (= 1 @attaches))
            (is (str/includes? (str err) (str "ShiftLefter: costume :alice — the owner of port " (:debug-port full-meta)
                                              " cannot be read (lsof is not installed), so custody's checks"
                                              " (a costume open by hand, another program on the port) did not run;"
                                              " wearing what answers on it."))
                (str err)))
          (finally (custody/end-run!)))))))

(deftest launch-without-lsof-says-custody-did-not-check
  (wardrobe/ensure-dirs! :alice)
  (wardrobe/save-costume-meta! :alice (hand-meta "sl costume launch"))
  (let [err (java.io.StringWriter.)]
    (with-redefs-fn (no-lsof-stubs (atom 0))
      (fn []
        (let [r (binding [*err* err] (costume/launch-costume! :alice))]
          (is (= :already-running (:status r)))
          (is (str/includes? (str err) "cannot be read (lsof is not installed)") (str err)))))))

(deftest take-costume-lets-the-run-wear-it-for-this-run-only
  (wardrobe/ensure-dirs! :alice)
  (wardrobe/save-costume-meta! :alice (hand-meta "sl costume init"))
  (let [attaches (atom 0)]
    (with-redefs-fn (alive-ours-stubs attaches)
      (fn []
        (custody/begin-run! "run-y" #{:alice})
        (try
          (is (= :connected (:status (costume/connect-costume! :alice))))
          (is (= 1 @attaches))
          (is (= "run-y" (:run-id (custody/read-lock :alice))) "the run holds the lock")
          (is (= :hand (get-in (wardrobe/load-costume-meta :alice) [:open-for :by]))
              "the record stays :hand (Tower Q3)")
          (finally (custody/end-run!)))
        (is (nil? (custody/read-lock :alice)) "released at the run's end")))))

(deftest the-repl-is-never-refused-for-a-hand-opened-costume
  (wardrobe/ensure-dirs! :alice)
  (wardrobe/save-costume-meta! :alice (hand-meta "sl costume launch"))
  (with-redefs-fn (alive-ours-stubs (atom 0))
    (fn []
      (is (= :connected (:status (costume/connect-costume! :alice))))
      (is (nil? (custody/read-lock :alice)) "the REPL takes no lock"))))

(deftest the-repl-refuses-while-a-live-run-wears-the-costume
  (wardrobe/ensure-dirs! :alice)
  (wardrobe/save-costume-meta! :alice (hand-meta "sl costume launch"))
  (let [p (.start (ProcessBuilder. ^java.util.List ["sleep" "30"]))]
    (try
      (spit (str (wardrobe/costume-dir :alice) "/worn-by.edn")
            (pr-str {:run-id "other-run" :pid (.pid p) :pid-started-at started}))
      (with-redefs-fn (alive-ours-stubs (atom 0))
        (fn []
          (let [r (costume/connect-costume! :alice)]
            (is (= :costume/worn-by-another (get-in r [:error :type])))
            (is (str/includes? (get-in r [:error :message]) "run other-run")))))
      (finally (.destroyForcibly p)))))

(deftest a-run-wears-a-costume-a-run-opened-and-records-its-own-relaunch
  (wardrobe/ensure-dirs! :bob)
  (wardrobe/save-costume-meta! :bob full-meta)
  (with-redefs [chrome/port-listener-pids (constantly [])
                chrome/probe-cdp (constantly {:status :dead})
                chrome/launch! (constantly {:pid 5151 :port 51234 :process nil})
                chrome/ensure-window! (constantly {:status :ok})
                session/connect-to-existing! (constantly {:ok {} :browser {:type :fake}})
                session/quit-driver! (constantly {:ok :quit})]
    (custody/begin-run! "run-z" #{})
    (try
      (is (= :connected (:status (costume/connect-costume! :bob))))
      (let [m (wardrobe/load-costume-meta :bob)]
        (is (= {:by :run :run-id "run-z"} (select-keys (:open-for m) [:by :run-id])))
        (is (= 5151 (:chrome-pid m)))
        (is (= started (:chrome-started-at m))))
      (finally (custody/end-run!)))))

(deftest a-stranger-on-the-port-is-never-worn-the-costume-moves-to-a-fresh-port
  (wardrobe/ensure-dirs! :carol)
  (wardrobe/save-costume-meta! :carol full-meta)
  (let [launched-on (atom nil)
        err (java.io.StringWriter.)]
    (with-redefs [chrome/port-listener-pids (constantly [777])
                  custody/process-command-line (constantly "Google Chrome --remote-debugging-port=51234")
                  chrome/allocate-port (constantly 52000)
                  chrome/launch! (fn [{:keys [port]}] (reset! launched-on port) {:pid 6161 :port port :process nil})
                  chrome/ensure-window! (constantly {:status :ok})
                  session/connect-to-existing! (constantly {:ok {} :browser {:type :fake}})
                  session/quit-driver! (constantly {:ok :quit})]
      (let [r (binding [*err* err] (costume/connect-costume! :carol))]
        (is (= :connected (:status r)))
        (is (= 52000 @launched-on))
        (is (= 52000 (:debug-port (wardrobe/load-costume-meta :carol))) "the new port is recorded")
        (is (str/includes? (str err) "held by another process (pid 777"))))))

(deftest launch-records-a-hand-opener-and-init-records-internal-launch-args
  (wardrobe/ensure-dirs! :dora)
  (wardrobe/save-costume-meta! :dora full-meta)
  (let [args (atom nil)]
    (with-redefs [chrome/port-listener-pids (constantly [])
                  chrome/probe-cdp (constantly {:status :dead})
                  chrome/launch! (fn [opts] (reset! args opts) {:pid 7171 :port (:port opts) :process nil})
                  chrome/ensure-window! (constantly {:status :ok})
                  chrome/allocate-port (constantly 53000)]
      (is (= :launched (:status (costume/launch-costume! :dora {:opened-via "sl costume launch"}))))
      (is (= {:by :hand :via "sl costume launch"}
             (select-keys (:open-for (wardrobe/load-costume-meta :dora)) [:by :via])))
      (testing "init with the internal test-only :extra-args records them and launches with them"
        (is (= :launched (:status (costume/init-costume! :eve {:extra-args ["--headless=new"]}))))
        (is (= ["--headless=new"] (:extra-args @args)))
        (is (= ["--headless=new"] (:launch-args-internal (wardrobe/load-costume-meta :eve))))
        (is (= "the REPL" (get-in (wardrobe/load-costume-meta :eve) [:open-for :via])))))))

(deftest close-shuts-the-costumes-own-browser-down-cleanly-and-never-kills
  (wardrobe/ensure-dirs! :fred)
  (wardrobe/save-costume-meta! :fred (hand-meta "sl costume launch"))
  (testing "nothing running"
    (with-redefs [chrome/port-listener-pids (constantly [])
                  chrome/probe-cdp (constantly {:status :dead})]
      (is (= :not-running (:status (costume/close-costume! :fred))))))
  (testing "a stranger on the port is not closed"
    (with-redefs [chrome/port-listener-pids (constantly [888])
                  custody/process-command-line (constantly "other --flag")
                  chrome/send-browser-close! (fn [_] (throw (ex-info "must not close" {})))]
      (is (= :costume/not-ours (get-in (costume/close-costume! :fred) [:error :type])))))
  (testing "the costume's own browser: Browser.close, wait for exit, custody cleared"
    (let [sent (atom nil)]
      (with-redefs [chrome/port-listener-pids (constantly [4242])
                    chrome/send-browser-close! (fn [port] (reset! sent port) {:ok :sent})
                    custody/process-alive? (constantly false)
                    chrome/kill-by-pid! (fn [_] (throw (ex-info "must not kill" {})))]
        (is (= {:status :closed :costume :fred :pid 4242} (costume/close-costume! :fred)))
        (is (= 51234 @sent))
        (is (nil? (:open-for (wardrobe/load-costume-meta :fred)))))))
  (testing "a browser that does not exit in time is reported, not killed"
    (wardrobe/save-costume-meta! :fred (hand-meta "sl costume launch"))
    (with-redefs [chrome/port-listener-pids (constantly [4242])
                  chrome/send-browser-close! (constantly {:ok :sent})
                  custody/process-alive? (constantly true)
                  chrome/kill-by-pid! (fn [_] (throw (ex-info "must not kill" {})))]
      (let [r (costume/close-costume! :fred {:wait-ms 100})]
        (is (= :costume/close-timed-out (get-in r [:error :type])))
        (is (str/includes? (get-in r [:error :message]) "it was not killed")))))
  (testing "refused while a live run wears it"
    (let [p (.start (ProcessBuilder. ^java.util.List ["sleep" "30"]))]
      (try
        (spit (str (wardrobe/costume-dir :fred) "/worn-by.edn")
              (pr-str {:run-id "r9" :pid (.pid p) :pid-started-at started}))
        (is (= :costume/worn-by-another (get-in (costume/close-costume! :fred) [:error :type])))
        (finally (.destroyForcibly p))))))

;; -----------------------------------------------------------------------------
;; Hand-over (Chair ruling 2026-11-19, "Yes hand-over, in 058")
;; -----------------------------------------------------------------------------

(deftest hand-over-changes-only-custody-and-a-run-then-wears-it-without-a-flag
  (wardrobe/ensure-dirs! :gina)
  (wardrobe/save-costume-meta! :gina (hand-meta "sl costume init"))
  (let [attaches (atom 0)]
    (with-redefs-fn (merge (alive-ours-stubs attaches)
                           {#'chrome/send-browser-close! (fn [_] (throw (ex-info "must not close" {})))
                            #'chrome/kill-by-pid! (fn [_] (throw (ex-info "must not kill" {})))
                            #'chrome/launch! (fn [_] (throw (ex-info "must not launch" {})))})
      (fn []
        (let [before (wardrobe/load-costume-meta :gina)
              r (costume/hand-over-costume! :gina {:via "sl costume hand-over"})
              after (wardrobe/load-costume-meta :gina)]
          (is (= {:status :handed-over :costume :gina :port 51234 :pid 4242} r))
          (is (= {:by :handed-over :via "sl costume hand-over"}
                 (select-keys (:open-for after) [:by :via])))
          (is (some? (get-in after [:open-for :at])))
          (is (= (select-keys before [:debug-port :chrome-pid :chrome-started-at :user-data-dir])
                 (select-keys after [:debug-port :chrome-pid :chrome-started-at :user-data-dir]))
              "the browser is untouched: same pid, start time, port and profile"))
        (testing "a run wears it with no --take-costume"
          (custody/begin-run! "run-h" #{})
          (try
            (is (= :connected (:status (costume/connect-costume! :gina))))
            (is (= 1 @attaches))
            (is (= "run-h" (:run-id (custody/read-lock :gina))))
            (is (= :handed-over (get-in (wardrobe/load-costume-meta :gina) [:open-for :by]))
                "wearing it does not change who opened it")
            (finally (custody/end-run!))))
        (testing "a later launch on the running browser takes it back: by hand again"
          (is (= :already-running (:status (costume/launch-costume! :gina {:opened-via "sl costume launch"}))))
          (is (= {:by :hand :via "sl costume launch"}
                 (select-keys (:open-for (wardrobe/load-costume-meta :gina)) [:by :via]))))))))

(deftest hand-over-refusals
  (wardrobe/ensure-dirs! :hal)
  (wardrobe/save-costume-meta! :hal (hand-meta "sl costume launch"))
  (testing "not running"
    (with-redefs [chrome/port-listener-pids (constantly [])
                  chrome/probe-cdp (constantly {:status :dead})]
      (let [r (costume/hand-over-costume! :hal)]
        (is (= :costume/not-running (get-in r [:error :type])))
        (is (str/includes? (get-in r [:error :message]) "nothing to hand over")))))
  (testing "a stranger on the port"
    (with-redefs [chrome/port-listener-pids (constantly [888])
                  custody/process-command-line (constantly "other --flag")]
      (is (= :costume/not-ours (get-in (costume/hand-over-costume! :hal) [:error :type])))))
  (testing "the port's owner cannot be read"
    (with-redefs [chrome/port-listener-pids (constantly [])
                  chrome/probe-cdp (constantly {:status :alive})]
      (is (= :costume/hand-over-unverifiable (get-in (costume/hand-over-costume! :hal) [:error :type])))))
  (testing "while a live run wears it"
    (let [p (.start (ProcessBuilder. ^java.util.List ["sleep" "30"]))]
      (try
        (spit (str (wardrobe/costume-dir :hal) "/worn-by.edn")
              (pr-str {:run-id "r10" :pid (.pid p) :pid-started-at started}))
        (with-redefs [chrome/port-listener-pids (constantly [4242])]
          (is (= :costume/worn-by-another (get-in (costume/hand-over-costume! :hal) [:error :type]))))
        (finally (.destroyForcibly p)))))
  (testing "every refusal leaves the record by hand"
    (is (= :hand (get-in (wardrobe/load-costume-meta :hal) [:open-for :by])))))

(deftest hand-over-of-a-missing-costume-is-not-found
  (is (= :costume/not-found (get-in (costume/hand-over-costume! :nobody) [:error :type]))))

;; -----------------------------------------------------------------------------
;; Destroy and list ask who serves the port (sl-5fn5, Warden 0.5.8)
;; -----------------------------------------------------------------------------

(defn- by-pid
  "A command-line stub: pids in `ours` run on the costume's profile; any
   other pid is another program."
  [ours]
  (fn [pid] (if (contains? ours pid) "chrome --user-data-dir=/tmp/test" "/usr/local/bin/some-server --port 51235")))

(def ^:private reused-meta
  {:debug-port 51235 :chrome-pid 21574 :user-data-dir "/tmp/test"})

(deftest destroy-never-kills-a-process-that-took-the-costumes-port
  (wardrobe/ensure-dirs! :reused)
  (wardrobe/save-costume-meta! :reused reused-meta)
  (let [killed (atom [])]
    (with-redefs [chrome/port-listener-pids (constantly [30906])
                  chrome/probe-cdp (constantly {:status :alive})
                  custody/process-command-line (by-pid #{})
                  chrome/kill-by-pid! (fn [pid] (swap! killed conj pid) {:killed true :pid pid})]
      (testing "unforced: refused, kept (sl-7zno)"
        (let [r (costume/destroy-costume! :reused)]
          (is (= :costume/port-held-by-another (get-in r [:error :type])))
          (is (str/includes? (get-in r [:error :message]) "pid 30906") "the holder is named")
          (is (wardrobe/costume-exists? :reused))))
      (testing "forced: deleted, nothing killed"
        (let [r (costume/destroy-costume! :reused {:force true})]
          (is (= :destroyed (:status r)))
          (is (= {:port 51235 :pid 30906} (:port-held-by r)) "the holder is named")
          (is (not (wardrobe/costume-exists? :reused)))))
      (is (= [] @killed) "nothing killed, forced or not"))))

(deftest the-costumes-live-browser-behind-another-listener-is-never-deleted-unforced
  ;; sl-7zno (a) with sl-2vvx: lsof listed another address's listener first,
  ;; identity read only it, and destroy without --force deleted the live
  ;; profile, reporting it was left alone.
  (wardrobe/ensure-dirs! :lived)
  (wardrobe/save-costume-meta! :lived reused-meta)
  (let [killed (atom [])]
    (with-redefs [chrome/port-listener-pids (constantly [30906 21574])
                  custody/process-command-line (by-pid #{21574})
                  chrome/kill-by-pid! (fn [pid] (swap! killed conj pid) {:killed true :pid pid})]
      (let [r (costume/destroy-costume! :lived)]
        (is (= :costume/browser-live (get-in r [:error :type])))
        (is (= 21574 (get-in r [:error :data :pid])) "the costume's own browser, the second listener")
        (is (wardrobe/costume-exists? :lived))
        (is (= [] @killed))))))

(deftest a-listener-whose-command-line-cannot-be-read-is-never-acted-on
  ;; sl-7zno (b): a failed ps made the costume's own Chrome a stranger.
  (wardrobe/ensure-dirs! :blurred)
  (wardrobe/save-costume-meta! :blurred (assoc reused-meta :chrome-started-at started
                                               :open-for {:by :run :run-id "r0" :at "T"}))
  (let [killed (atom [])
        launches (atom 0)
        attaches (atom 0)
        before (slurp (str (wardrobe/costume-dir :blurred) "/browser-meta.edn"))]
    (with-redefs [chrome/port-listener-pids (constantly [21574])
                  custody/process-command-line (constantly nil)
                  chrome/kill-by-pid! (fn [pid] (swap! killed conj pid) {:killed true :pid pid})
                  chrome/launch! (fn [& _] (swap! launches inc) (throw (ex-info "no launch" {})))
                  chrome/ensure-window! (fn [& _] (throw (ex-info "no window" {})))
                  session/connect-to-existing! (fn [& _] (swap! attaches inc) {:error {:message "no attach"}})]
      (testing "destroy unforced: refused, kept"
        (let [r (costume/destroy-costume! :blurred)]
          (is (:error r))
          (is (not= :destroyed (:status r)))
          (is (wardrobe/costume-exists? :blurred))))
      (testing "close and hand-over say which listener cannot be read"
        (doseq [r [(costume/close-costume! :blurred) (costume/hand-over-costume! :blurred)]]
          (is (str/includes? (get-in r [:error :message]) "command line of pid 21574"))))
      (testing "wear and launch refuse (J3): neither attaches nor launches"
        (is (= :costume/owner-unreadable (get-in (costume/launch-costume! :blurred) [:error :type])))
        (let [r (binding [*err* (java.io.StringWriter.)] (costume/connect-costume! :blurred))]
          (is (:error r))
          (is (str/includes? (str (get-in r [:error :message])) "command line of pid 21574"))))
      (is (zero? @launches))
      (is (zero? @attaches))
      (is (= [] @killed))
      (is (= before (slurp (str (wardrobe/costume-dir :blurred) "/browser-meta.edn"))) "nothing written"))))

(deftest launch-is-refused-while-a-live-run-wears-the-costume
  ;; sl-goml (Warden A20): launch answered already-running and rewrote the
  ;; record to opened by hand under a live run.
  (wardrobe/ensure-dirs! :busy)
  (wardrobe/save-costume-meta! :busy (assoc reused-meta :chrome-started-at started
                                            :open-for {:by :run :run-id "r12" :at "T"}))
  (let [p (.start (ProcessBuilder. ^java.util.List ["sleep" "30"]))
        windows (atom 0)
        launches (atom 0)
        meta-file (str (wardrobe/costume-dir :busy) "/browser-meta.edn")]
    (try
      (spit (str (wardrobe/costume-dir :busy) "/worn-by.edn")
            (pr-str {:run-id "r12" :pid (.pid p) :pid-started-at (custody/process-started-at (.pid p))}))
      (let [before (slurp meta-file)]
        (with-redefs [custody/process-started-at (let [real (custody/process-started-at (.pid p))]
                                                   (fn [pid] (if (= pid (.pid p)) real started)))
                      chrome/port-listener-pids (constantly [21574])
                      custody/process-command-line (by-pid #{21574})
                      chrome/ensure-window! (fn [& _] (swap! windows inc) {:status :ok})
                      chrome/launch! (fn [& _] (swap! launches inc) (throw (ex-info "no launch" {})))]
          (let [r (costume/launch-costume! :busy {:opened-via "sl costume launch"})]
            (is (= :costume/worn-by-another (get-in r [:error :type])))
            (is (str/includes? (get-in r [:error :message]) "r12") "the holder is named")))
        (is (= before (slurp meta-file)) "the record is not rewritten")
        (is (zero? @windows) "no window opened")
        (is (zero? @launches)))
      (finally (.destroyForcibly p)))))

(deftest list-says-dead-when-another-process-holds-the-port
  (wardrobe/ensure-dirs! :reused)
  (wardrobe/save-costume-meta! :reused (assoc reused-meta :chrome-started-at started
                                              :open-for {:by :hand :via "sl costume launch" :at "T"}))
  (with-redefs [chrome/port-listener-pids (constantly [30906])
                chrome/probe-cdp (constantly {:status :alive})
                custody/process-command-line (by-pid #{})]
    (let [c (first (filter #(= :reused (keyword (name (:name %)))) (costume/list-costumes)))]
      (is (= :dead (:status c)))
      (is (= {:port 51235 :pid 30906} (:port-held-by c)))
      (is (nil? (:open-for c)) "a stale opener is not shown for a browser that is not running"))))

(deftest destroy-force-without-lsof-kills-the-recorded-pid-only-on-the-costumes-profile
  (testing "the recorded pid runs on another profile: refused, nothing killed, kept"
    (wardrobe/ensure-dirs! :blind)
    (wardrobe/save-costume-meta! :blind reused-meta)
    (let [killed (atom [])]
      (with-redefs [chrome/port-listener-pids (constantly [])
                    chrome/probe-cdp (constantly {:status :alive})
                    custody/process-alive? (constantly true)
                    custody/process-command-line (by-pid #{})
                    chrome/kill-by-pid! (fn [pid] (swap! killed conj pid) {:killed true :pid pid})]
        (let [r (costume/destroy-costume! :blind {:force true})]
          (is (= :costume/destroy-unverifiable (get-in r [:error :type])))
          (is (= [] @killed))
          (is (wardrobe/costume-exists? :blind))))))
  (testing "the recorded pid runs on the costume's profile: it alone is killed, then deleted"
    (let [killed (atom [])
          alive (atom true)]
      (with-redefs [chrome/port-listener-pids (constantly [])
                    chrome/probe-cdp (fn [& _] (if @alive {:status :alive} {:status :dead}))
                    custody/process-alive? (constantly true)
                    custody/process-command-line (by-pid #{21574})
                    chrome/kill-by-pid! (fn [pid] (swap! killed conj pid) (reset! alive false) {:killed true :pid pid})]
        (is (= :destroyed (:status (costume/destroy-costume! :blind {:force true}))))
        (is (= [21574] @killed))))))

(deftest destroy-is-refused-while-a-live-run-wears-the-costume-even-forced
  (wardrobe/ensure-dirs! :worn)
  (wardrobe/save-costume-meta! :worn reused-meta)
  (let [p (.start (ProcessBuilder. ^java.util.List ["sleep" "30"]))
        killed (atom [])]
    (try
      (spit (str (wardrobe/costume-dir :worn) "/worn-by.edn")
            (pr-str {:run-id "r11" :pid (.pid p) :pid-started-at started}))
      (with-redefs [chrome/port-listener-pids (constantly [21574])
                    chrome/kill-by-pid! (fn [pid] (swap! killed conj pid) {:killed true :pid pid})]
        (is (= :costume/worn-by-another (get-in (costume/destroy-costume! :worn {:force true}) [:error :type])))
        (is (= [] @killed))
        (is (wardrobe/costume-exists? :worn)))
      (finally (.destroyForcibly p)))))

(deftest every-launch-on-a-fresh-port-records-that-port
  ;; Tower's condition on sl-5fn5: deleting on :stranger rests on the meta's
  ;; port being the costume's. Every door that launches the costume's Chrome
  ;; on a port other than the recorded one records the port it used, and
  ;; destroy then finds the costume's browser THERE, not the stranger.
  (let [stranger 777
        stub (fn [launched-pid]
               {#'chrome/port-listener-pids (fn [port] (if (= port 51234) [stranger] [launched-pid]))
                #'custody/process-command-line (by-pid #{launched-pid})
                #'chrome/probe-cdp (constantly {:status :alive})
                #'chrome/ensure-window! (constantly {:status :ok})
                #'session/connect-to-existing! (constantly {:ok {} :browser {:type :fake}})
                #'session/quit-driver! (constantly {:ok :quit})})]
    (doseq [[door pid fresh go] [["sl costume launch" 7272 53001 #(costume/launch-costume! % {:opened-via "sl costume launch"})]
                                 ["a REPL connect" 7373 53002 #(costume/connect-costume! %)]
                                 ["a run's wear" 7474 53003 (fn [n] (custody/begin-run! "run-fresh" #{})
                                                              (try (costume/connect-costume! n)
                                                                   (finally (custody/end-run!))))]]]
      (testing door
        (wardrobe/ensure-dirs! :moved)
        (wardrobe/save-costume-meta! :moved full-meta)
        (with-redefs-fn (merge (stub pid)
                               {#'chrome/allocate-port (constantly fresh)
                                #'chrome/launch! (fn [{:keys [port]}] {:pid pid :port port :process nil})})
          (fn []
            (binding [*err* (java.io.StringWriter.)] (go :moved))
            (let [m (wardrobe/load-costume-meta :moved)]
              (is (= fresh (:debug-port m)) "the fresh port is recorded")
              (is (= pid (:chrome-pid m))))
            (let [r (costume/destroy-costume! :moved)]
              (is (= :costume/browser-live (get-in r [:error :type]))
                  "destroy finds the costume's browser on the recorded fresh port")
              (is (= pid (get-in r [:error :data :pid]))))))
        (reset! @#'costume/live-wearers {})
        (wardrobe/delete-costume! :moved)))
    (testing "init records the port it allocated"
      (with-redefs [chrome/allocate-port (constantly 53004)
                    chrome/launch! (fn [{:keys [port]}] {:pid 7575 :port port :process nil})
                    chrome/ensure-window! (constantly {:status :ok})]
        (costume/init-costume! :fresh-init)
        (is (= 53004 (:debug-port (wardrobe/load-costume-meta :fresh-init))))))))

(deftest launch-takes-back-a-running-costume-a-run-opened
  ;; sl-yjjg: a run relaunched the costume and Chrome stayed up; a person
  ;; runs `sl costume launch` to log in again. The next run must ask.
  (wardrobe/ensure-dirs! :rita)
  (wardrobe/save-costume-meta! :rita (assoc full-meta :chrome-pid 4242 :chrome-started-at started
                                            :open-for {:by :run :run-id "run-old" :at "T"}))
  (let [attaches (atom 0)]
    (with-redefs-fn (merge (alive-ours-stubs attaches)
                           {#'chrome/launch! (fn [_] (throw (ex-info "must not launch" {})))})
      (fn []
        (is (= :already-running (:status (costume/launch-costume! :rita {:opened-via "sl costume launch"}))))
        (is (= {:by :hand :via "sl costume launch"}
               (select-keys (:open-for (wardrobe/load-costume-meta :rita)) [:by :via])))
        (custody/begin-run! "run-next" #{})
        (try
          (is (= :costume/open-by-hand (get-in (costume/connect-costume! :rita) [:error :type])))
          (is (zero? @attaches))
          (finally (custody/end-run!)))))))

;; -----------------------------------------------------------------------------
;; Costume names (sl-a8j1, Warden A18): one rule on every verb
;; -----------------------------------------------------------------------------
;;
;; A costume is the folder (wardrobe)/(name). An empty name is the wardrobe
;; itself and ".." its parent, so `sl costume destroy "" --force` deleted
;; every costume. These tests nest the wardrobe two levels inside the
;; fixture's temp dir, so even the old code's worst case deletes only what
;; this test made; and the Chrome launcher throws, so no browser can start.

(defn- with-nested-wardrobe
  "Run `f` with the wardrobe at <temp>/w/wardrobe holding one costume,
   finance, whose profile holds a Cookies file, and a sentinel file beside
   the wardrobe. `f` gets {:wardrobe :cookies :sentinel :launches}."
  [f]
  (let [parent (str *test-wardrobe* "/w")
        w (str parent "/wardrobe")
        cookies (str w "/finance/chrome-profile/Cookies")
        sentinel (str parent "/NOT-A-COSTUME.txt")
        launches (atom 0)]
    (fs/create-dirs (fs/parent cookies))
    (spit cookies "session=live")
    (spit sentinel "keep")
    (with-redefs [wardrobe/wardrobe-dir (constantly w)
                  chrome/launch! (fn [& _] (swap! launches inc)
                                   (throw (ex-info "no browser may start in this test" {})))]
      (f {:wardrobe w :cookies cookies :sentinel sentinel :launches launches}))))

(defn- quiet-cmd
  "`sl costume …` as the CLI runs it, output swallowed; → the exit code,
   or :threw."
  [& args]
  (let [[arguments options] (if (map? (last args)) [(butlast args) (last args)] [args {}])]
    (binding [*out* (java.io.StringWriter.) *err* (java.io.StringWriter.)]
      (try (shiftlefter.core/costume-cmd (vec (cons "costume" arguments)) options)
           (catch Throwable _ :threw)))))

(deftest destroy-of-an-empty-name-deletes-nothing
  (with-nested-wardrobe
    (fn [{:keys [cookies sentinel]}]
      (is (= 2 (quiet-cmd "destroy" "" {:force true})) "an empty name is a usage error")
      (is (fs/exists? cookies) "another costume's saved login survives")
      (is (fs/exists? sentinel)))))

(deftest destroy-of-dot-dot-deletes-nothing
  (with-nested-wardrobe
    (fn [{:keys [wardrobe cookies sentinel]}]
      (is (= 2 (quiet-cmd "destroy" ".." {:force true})) "\"..\" is not a costume name")
      (is (fs/exists? wardrobe) "the wardrobe survives")
      (is (fs/exists? cookies))
      (is (fs/exists? sentinel) "and what sits beside it"))))

(deftest every-verb-that-takes-a-name-refuses-one-that-is-not-a-costume-name
  (with-nested-wardrobe
    (fn [{:keys [wardrobe cookies launches]}]
      (let [before (set (map str (fs/list-dir wardrobe)))]
        (doseq [verb ["init" "launch" "hand-over" "close" "destroy"]
                bad ["" "." ".." "a/b" "../x" "-rf" "_x" "fin ance"]]
          (is (= 2 (quiet-cmd verb bad {:force true})) (str verb " " (pr-str bad))))
        (is (= before (set (map str (fs/list-dir wardrobe)))) "init made no folder, inside or out")
        (is (zero? @launches) "no browser was asked for")
        (is (fs/exists? cookies))))))

(deftest the-api-refuses-a-name-that-is-not-a-costume-name
  (with-nested-wardrobe
    (fn [{:keys [cookies launches]}]
      (doseq [bad [(keyword "") (keyword "..") (keyword "a/b") :a/finance "" ".."]]
        (is (= :costume/invalid-name (get-in (costume/destroy-costume! bad {:force true}) [:error :type])) (pr-str bad))
        (is (= :costume/invalid-name (get-in (costume/init-costume! bad) [:error :type])) (pr-str bad))
        (is (= :costume/invalid-name (get-in (costume/launch-costume! bad) [:error :type])) (pr-str bad))
        (is (= :costume/invalid-name (get-in (costume/close-costume! bad) [:error :type])) (pr-str bad))
        (is (= :costume/invalid-name (get-in (costume/hand-over-costume! bad) [:error :type])) (pr-str bad))
        (is (= :costume/invalid-name (get-in (costume/connect-costume! bad) [:error :type])) (pr-str bad)))
      (is (str/includes? (get-in (costume/destroy-costume! "") [:error :message])
                         "starting with a letter or a digit"))
      (is (zero? @launches))
      (is (fs/exists? cookies))
      (testing "the backstop: no path is made of a name that is not a costume name"
        (is (thrown-with-msg? clojure.lang.ExceptionInfo #"Not a costume name"
                              (wardrobe/costume-dir "..")))))))

(deftest a-costume-folder-that-is-a-link-out-of-the-wardrobe-is-never-deleted
  (with-nested-wardrobe
    (fn [{:keys [wardrobe]}]
      (let [outside (str *test-wardrobe* "/elsewhere")
            precious (str outside "/precious.txt")]
        (fs/create-dirs outside)
        (spit precious "keep")
        (fs/create-sym-link (str wardrobe "/evil") outside)
        (is (= 1 (quiet-cmd "destroy" "evil" {:force true})) "a link is not a costume: not found")
        (is (fs/exists? precious))
        (is (thrown-with-msg? clojure.lang.ExceptionInfo #"not a folder directly inside the wardrobe"
                              (wardrobe/delete-costume! :evil)))
        (is (fs/exists? precious))
        (is (not (some #{"evil"} (wardrobe/list-costumes))))))))

(deftest list-shows-only-folders-a-verb-can-name-and-counts-the-rest
  (with-nested-wardrobe
    (fn [{:keys [wardrobe]}]
      (fs/create-dirs (str wardrobe "/.hidden"))
      (fs/create-dirs (str wardrobe "/_x"))
      (is (= ["finance"] (wardrobe/list-costumes)))
      (is (= [".hidden" "_x"] (wardrobe/not-costume-folders)))
      (let [err (java.io.StringWriter.)
            out (java.io.StringWriter.)
            code (binding [*out* out *err* err]
                   (shiftlefter.core/costume-cmd ["costume" "list"] {}))]
        (is (= 0 code))
        (is (str/includes? (str out) "finance"))
        (is (not (str/includes? (str out) "_x")))
        (is (str/includes? (str err) "2 folders in the wardrobe not named as a costume"))
        (is (str/includes? (str err) "\".hidden\", \"_x\""))))))

(deftest the-one-name-rule
  (doseq [ok ["finance" "a" "A9" "work.2" "team_a-b" "1st"]]
    (is (names/valid-costume-name? ok) ok)
    (is (names/valid-costume-name? (keyword ok)) ok))
  (doseq [bad ["" "." ".." ".hidden" "_x" "-rf" "a/b" "../x" "a b" "é" "a\\b"]]
    (is (not (names/valid-costume-name? bad)) (pr-str bad)))
  (is (not (names/valid-costume-name? :a/b)) "a namespaced keyword is not a costume name")
  (is (not (names/valid-costume-name? nil)))
  (testing "--take-costume uses it"
    (is (seq (:errors (clojure.tools.cli/parse-opts ["run" "--take-costume" ".."] shiftlefter.core/cli-options))))
    (is (empty? (:errors (clojure.tools.cli/parse-opts ["run" "--take-costume" "finance"] shiftlefter.core/cli-options))))))

(deftest the-glossary-and-the-config-hold-costume-names-to-the-rule-at-load
  (testing "a subject's :wears"
    (is (s/valid? ::glossary/subjects {:admin {:desc "Admin" :wears :finance}}))
    (is (not (s/valid? ::glossary/subjects {:admin {:desc "Admin" :wears (keyword "..")}})))
    (is (not (s/valid? ::glossary/subjects {:admin {:desc "Admin" :wears :a/b}}))))
  (testing "a persona's own :wears"
    (is (s/valid? ::glossary/instance-meta-entry {:wears :finance}))
    (is (s/valid? ::glossary/instance-meta-entry {:wears nil}))
    (is (not (s/valid? ::glossary/instance-meta-entry {:wears (keyword "")}))))
  (testing "a :costumes key"
    (is (empty? (config/validate-costumes-config {:interfaces {:web {}} :costumes {:finance {:interface :web}}})))
    (is (= [:config/invalid-costume-name]
           (map :type (config/validate-costumes-config {:interfaces {:web {}} :costumes {(keyword "..") {:interface :web}}}))))))

;; -----------------------------------------------------------------------------
;; -n on a verb with no dry run (sl-kp3v, Warden B06)
;; -----------------------------------------------------------------------------

(deftest dry-run-on-a-costume-verb-is-refused-and-does-nothing
  (with-nested-wardrobe
    (fn [{:keys [cookies]}]
      (doseq [flag ["-n" "--dry-run"]]
        (let [err (java.io.StringWriter.)
              code (binding [*out* (java.io.StringWriter.) *err* err]
                     (shiftlefter.core/dispatch ["costume" "destroy" "finance" "--force" flag]))]
          (is (= 2 code) flag)
          (is (fs/exists? cookies) (str "destroy " flag " destroyed nothing"))
          (is (str/includes? (str err) "sl run") "the refusal says where a dry run lives"))))))

;; -----------------------------------------------------------------------------
;; The run's end releases what the run wore (sl-8j8g, Warden A12)
;; -----------------------------------------------------------------------------

(deftest the-runs-end-releases-every-costume-it-wore-and-nothing-else
  ;; A cold run that wore a costume on WebDriver left its ChromeDriver
  ;; running (parent pid 1) after exit: nothing released a :persistent
  ;; capability, and custody/end-run! deleted the lock only.
  (reset! @#'costume/live-wearers {})
  (doseq [n [:worn-a :worn-b :repl-one]]
    (wardrobe/ensure-dirs! n)
    (wardrobe/save-costume-meta! n full-meta))
  (let [released (atom [])
        registry (fake-attach-registry
                  (fn [_ port] {:ok {:browser {:type :fake :port port}
                                     :release #(swap! released conj port)
                                     :alive? (constantly true)}}))
        wear (fn [n port]
               (with-redefs [wardrobe/load-costume-meta (fn [_] (assoc full-meta :debug-port port))]
                 (costume/connect-costume! n {:adapter :fakeweb :registry registry})))]
    (with-redefs [chrome/probe-cdp (constantly {:status :alive})
                  chrome/ensure-window! (constantly {:status :ok})
                  chrome/port-listener-pids (constantly [])]
      (binding [*err* (java.io.StringWriter.)]
        (is (= :connected (:status (wear :repl-one 1))) "the REPL's wearer, outside any run")
        (custody/begin-run! "run-8j8g" #{})
        (is (= :connected (:status (wear :worn-a 2))))
        (is (= :connected (:status (wear :worn-b 3))))
        (is (= [] @released) "nothing released while the run is on")
        (costume/end-run!))
      (is (= #{2 3} (set @released)) "both of the run's attaches released, once each")
      (is (= 2 (count @released)))
      (is (= [:repl-one] (mapv :costume (costume/custody-snapshot))) "the REPL's attach is untouched")
      (is (nil? (custody/current-run)) "the run is forgotten")
      (is (nil? (custody/read-lock :worn-a)) "the lock is released with the attach")
      (testing "a second run (the daemon) releases at its own end, not at daemon stop"
        (custody/begin-run! "run-8j8g-2" #{})
        (binding [*err* (java.io.StringWriter.)] (wear :worn-a 4))
        (costume/end-run!)
        (is (= 4 (last @released))))))
  (reset! @#'costume/live-wearers {}))
