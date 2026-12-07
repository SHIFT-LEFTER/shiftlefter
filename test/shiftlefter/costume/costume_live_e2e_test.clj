(ns ^:e2e shiftlefter.costume.costume-live-e2e-test
  "Costumes, live, on both backends (sl-3j7c). Headless only: every costume
   here is made with the internal test-only `:extra-args`
   [\"--headless=new\"], recorded in its meta, so every later launch of it —
   by a run included — is headless too. The installed Google Chrome only;
   any other build gets --use-mock-keychain (a non-Google build otherwise
   asks the macOS keychain on screen).

   Every process stopped here is stopped through a pid this test obtained:
   the costume's recorded Chrome pid, or a child JVM it started. Every
   folder removed is one it recorded creating.

   Gated like the other live tests: the WebDriver half on
   SHIFTLEFTER_LIVE_WEBDRIVER, the Playwright half on
   SHIFTLEFTER_LIVE_PLAYWRIGHT=1; most cases need both."
  (:require [babashka.fs :as fs]
            [cheshire.core :as json]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [etaoin.api :as eta]
            [org.httpkit.server :as http]
            [shiftlefter.browser.chrome :as chrome]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.config.user :as user-config]
            [shiftlefter.costume :as costume]
            [shiftlefter.costume.custody :as custody]
            [shiftlefter.costume.wardrobe :as wardrobe]
            [shiftlefter.demo.fixture.handler :as fh]
            [shiftlefter.examples.e2e-helpers :as e2e]
            [shiftlefter.project-context :as project-context]
            [shiftlefter.runner.core :as rc]
            [shiftlefter.webdriver.etaoin.session :as session]
            [shiftlefter.webdriver.playwright.browser :as pwb]))

(def ^:private both? (and e2e/live? e2e/live-playwright?))

;; -----------------------------------------------------------------------------
;; The world: a temp project, the fixture's login, a header echo
;; -----------------------------------------------------------------------------

(defn- free-port [] (with-open [s (java.net.ServerSocket. 0)] (.getLocalPort s)))

(defn- headless-args []
  (let [bin (str (chrome/find-binary))]
    (cond-> ["--headless=new"]
      (not (str/includes? bin "/Google Chrome.app/")) (conj "--use-mock-keychain"))))

(def ^:private posts-html
  "Three posts, each an instance of a collection, with an author inside;
   clicking an author writes its text into #clicked (sl-xfmn)."
  (str "<html><body>"
       "<article class='post'><span class='author' onclick=\"clicked.textContent=this.textContent\">a1</span></article>"
       "<article class='post'><span class='author' onclick=\"clicked.textContent=this.textContent\">a2</span></article>"
       "<article class='post'><span class='author' onclick=\"clicked.textContent=this.textContent\">a3</span></article>"
       "<p id='clicked'>none</p></body></html>"))

(defn- start-app!
  "The fixture's login and dashboard (alice / secret1), plus /echo (the
   X-Probe request header it received), /page (a blank page) and /posts and
   /posts2 (`posts-html`)."
  []
  (let [port (free-port)
        fixture (fh/build-handler {:users {"alice" "secret1"} :pages [:login :dashboard]})
        handler (fn [{:keys [uri headers] :as req}]
                  (case uri
                    "/echo" {:status 200 :headers {"Content-Type" "text/plain" "Cache-Control" "no-store"}
                             :body (str "hdr=" (get headers "x-probe" "none"))}
                    "/page" {:status 200 :headers {"Content-Type" "text/html"} :body "<html><body><p>page</p></body></html>"}
                    ("/posts" "/posts2") {:status 200 :headers {"Content-Type" "text/html"} :body posts-html}
                    (fixture req)))
        stop (http/run-server handler {:ip "127.0.0.1" :port port})]
    {:base (str "http://127.0.0.1:" port) :stop stop}))

(defn- temp-project!
  "A temp project dir with an sl/ whose web interface uses `adapter`, a
   costume :alice declared on it, and :user/alice wearing it."
  [adapter base]
  (let [dir (str (fs/create-temp-dir {:prefix "sl-costume-live-"}))
        sl (fs/path dir "sl")]
    (fs/create-dirs (fs/path sl "features"))
    (fs/create-dirs (fs/path sl "glossary"))
    (spit (str (fs/path sl "shiftlefter.edn"))
          (pr-str {:interfaces {:web {:type :web :adapter adapter :config {:headless true}}}
                   :costumes {:alice {:interface :web}}}))
    (spit (str (fs/path sl "glossary" "subjects.edn"))
          (pr-str {:subjects {:user {:desc "a user" :instances [{:id :alice :wears :alice}]}}}))
    (spit (str (fs/path sl "features" "wear.feature"))
          (str "Feature: wearing a costume\n\n"
               "  Scenario: alice is logged in already\n"
               "    When :user/alice opens the browser to '" base "/dashboard'\n"
               "    Then :user/alice should see 'Welcome, alice!'\n"))
    dir))

(defn- ctx-of [dir] (project-context/resolve {:invocation-root dir}))

(defmacro ^:private in-project [dir & body]
  `(binding [wardrobe/*project-context* (ctx-of ~dir)] ~@body))

(defn- run-project [dir & {:as more}]
  (let [out (java.io.StringWriter.) err (java.io.StringWriter.)
        result (binding [*out* out *err* err]
                 (rc/execute! (merge {:paths [(str dir "/sl/features/")]
                                      :config-path (str dir "/sl/shiftlefter.edn")
                                      :no-color true :results-dir? false}
                                     more)))]
    {:result result :out (str out) :err (str err)}))

(defn- stop-costume!
  "Close the costume cleanly; if its RECORDED Chrome is still alive after
   that, stop it by that pid (this test launched it)."
  [name]
  (let [r (costume/close-costume! name)
        pid (:chrome-pid (wardrobe/load-costume-meta name))]
    (when (and pid (custody/process-alive? pid)
               (custody/names-profile? (custody/process-command-line pid)
                                       (:user-data-dir (wardrobe/load-costume-meta name))))
      (chrome/kill-by-pid! pid))
    r))

(defn- release-repl-wearer! [name]
  (#'costume/release-wearer! name))

;; -----------------------------------------------------------------------------
;; Raw reads, both backends, outside costume.clj (for the regression test)
;; -----------------------------------------------------------------------------

(def ^:private read-js
  "async () => { const r = {};
     r.vp = innerWidth + 'x' + innerHeight;
     r.dark = matchMedia('(prefers-color-scheme: dark)').matches;
     r.reduce = matchMedia('(prefers-reduced-motion: reduce)').matches;
     r.forced = matchMedia('(forced-colors: active)').matches;
     r.print = matchMedia('print').matches;
     r.online = navigator.onLine;
     r.init = String(window.__probe);
     r.year = new Date().getFullYear();
     try { r.echo = await (await fetch('/echo', {cache: 'no-store'})).text() } catch (e) { r.echo = 'ERR' }
     return JSON.stringify(r) }")

(defn- wd-read [port base]
  (let [r (session/connect-to-existing! {:port port :path-driver (user-config/resolve-chromedriver-path {})})
        d (:etaoin-driver r)]
    (try
      (eta/go d (str base "/page"))
      (json/parse-string (eta/js-async d (str "var cb = arguments[arguments.length - 1]; (" read-js ")().then(cb);")) true)
      (finally (session/quit-driver! d)))))

(defn- pw-read [port base]
  (let [b (pwb/connect-playwright-over-cdp {:endpoint (str "http://127.0.0.1:" port)})]
    (try
      (let [page (pwb/page-of b)]
        (.navigate ^com.microsoft.playwright.Page page (str base "/page"))
        (json/parse-string (.evaluate ^com.microsoft.playwright.Page page read-js) true))
      (finally (pwb/close-playwright-browser b)))))

;; -----------------------------------------------------------------------------
;; Child JVMs (started here, stopped by their own Process)
;; -----------------------------------------------------------------------------

(defn- child! [code]
  (let [cp (System/getProperty "java.class.path")
        p (.start (doto (ProcessBuilder. ^java.util.List ["java" "-cp" cp "clojure.main" "-e" code])
                    (.redirectErrorStream true)))]
    {:process p :reader (io/reader (.getInputStream p))}))

(defn- read-until! [{:keys [reader]} marker]
  (loop [lines []]
    (if-let [l (.readLine ^java.io.BufferedReader reader)]
      (if (str/starts-with? l marker) (conj lines l) (recur (conj lines l)))
      lines)))

(defn- driver-dir-line
  "The child's own report of its unpacked Playwright driver folder."
  [lines]
  (some #(second (re-find #"^CHILD-DRIVER-DIR (playwright-java-\d+)" %)) lines))

(def ^:private print-driver-dir
  "(doseq [h (iterator-seq (.iterator (.descendants (java.lang.ProcessHandle/current))))]
     (when-let [d (second (re-find #\"/(playwright-java-[0-9]+)/\" (:out (clojure.java.shell/sh \"ps\" \"-ww\" \"-o\" \"args=\" \"-p\" (str (.pid h))))))]
       (println \"CHILD-DRIVER-DIR\" d)))")

(def ^:private print-descendants
  "(require 'clojure.string) (println \"CHILD-DESCENDANTS\" (clojure.string/join \",\" (map #(.pid %) (iterator-seq (.iterator (.descendants (java.lang.ProcessHandle/current)))))))")

(defn- descendant-pids [lines]
  (some #(when-let [m (second (re-find #"^CHILD-DESCENDANTS ([0-9,]*)" %))]
           (vec (keep parse-long (str/split m #","))))
        lines))

(defn- kill-child!
  "SIGKILL the child JVM through its own Process, then stop any of the
   descendants it REPORTED that are still alive, by those pids (a killed
   JVM's ChromeDriver would otherwise be orphaned)."
  [c lines]
  (.destroyForcibly ^Process (:process c))
  (.waitFor ^Process (:process c) 10 java.util.concurrent.TimeUnit/SECONDS)
  (Thread/sleep 1000)
  (doseq [pid (descendant-pids lines)
          :when (custody/process-alive? pid)]
    (some-> (java.lang.ProcessHandle/of pid) (.orElse nil) .destroyForcibly)))

(defn- artifacts-dirs
  "Names of the playwright-artifacts-* folders in the temp folder now."
  []
  (into #{} (comp (map #(str (fs/file-name %)))
                  (filter #(str/starts-with? % "playwright-artifacts-")))
        (fs/list-dir (System/getProperty "java.io.tmpdir"))))

(defn- rmdir-new-empty-artifacts!
  "A killed Playwright leaves an EMPTY playwright-artifacts-* folder whose
   name Playwright chose, so it cannot be recorded. Removed only when all
   three hold (Tower's ruling): it is NEW against `before` (a listing taken
   before the case), it is EMPTY, and it goes with an rmdir (Files/delete,
   which refuses a non-empty directory) — never anything recursive."
  [before]
  (doseq [n (remove before (artifacts-dirs))
          :let [p (fs/path (System/getProperty "java.io.tmpdir") n)]
          :when (and (fs/directory? p) (empty? (fs/list-dir p)))]
    (java.nio.file.Files/delete p)))

(defn- remove-recorded-driver-dir! [d]
  (when (and d (re-matches #"playwright-java-\d+" d))
    (let [p (fs/path (System/getProperty "java.io.tmpdir") d)]
      (when (fs/exists? p) (fs/delete-tree p)))))

;; -----------------------------------------------------------------------------
;; 1. Does a costume's Chrome outlive the JVM that launched it?
;; -----------------------------------------------------------------------------

(deftest a-costumes-chrome-outlives-the-jvm-that-launched-it
  (if-not e2e/live?
    (is true "live WebDriver tests disabled")
    (let [dir (str (fs/create-temp-dir {:prefix "sl-costume-outlive-"}))]
      (spit (str (fs/path (fs/create-dirs (fs/path dir "sl")) "shiftlefter.edn")) "{}")
      (try
        (let [c (child! (str "(require 'shiftlefter.costume 'shiftlefter.costume.wardrobe 'shiftlefter.project-context)"
                             "(binding [shiftlefter.costume.wardrobe/*project-context* (shiftlefter.project-context/resolve {:invocation-root " (pr-str dir) "})]"
                             "  (prn (shiftlefter.costume/init-costume! :out {:extra-args " (pr-str (headless-args)) "})))"
                             "(shutdown-agents) (System/exit 0)"))
              _ (.waitFor ^Process (:process c) 60 java.util.concurrent.TimeUnit/SECONDS)
              _ (Thread/sleep 3000)]
          (in-project dir
            (let [m (wardrobe/load-costume-meta :out)]
              (is (some? m) "the child made the costume")
              (is (not (.isAlive ^Process (:process c))) "the launching JVM has exited")
              (is (custody/process-alive? (:chrome-pid m)) "its Chrome is still running")
              (is (= :ours (:status (custody/browser-identity m))))
              (is (= :closed (:status (stop-costume! :out)))))))
        (finally (fs/delete-tree dir))))))

;; -----------------------------------------------------------------------------
;; 2. One costume, both backends, four hops
;; -----------------------------------------------------------------------------

(defn- logged-in? [b base]
  (bp/open-to! b (str base "/dashboard"))
  (Thread/sleep 300)
  (str/includes? (str (bp/get-text b {:q {:css "body"}})) "Welcome, alice"))

(deftest one-costume-worn-by-both-backends-four-hops
  (if-not both?
    (is true "live tests need both backends")
    (let [{:keys [base stop]} (start-app!)
          dir (temp-project! :etaoin base)]
      (try
        (in-project dir
          (is (= :launched (:status (costume/init-costume! :alice {:extra-args (headless-args)}))))
          (let [wd1 (:browser (costume/connect-costume! :alice))]
            (bp/open-to! wd1 (str base "/login"))
            (bp/fill! wd1 {:q {:id "username"}} "alice")
            (bp/fill! wd1 {:q {:id "password"}} "secret1")
            (bp/click! wd1 {:q {:css "button[type='submit']"}})
            (Thread/sleep 500)
            (is (logged-in? wd1 base) "hop 0: logged in through WebDriver"))
          (doseq [[hop adapter] [[1 :playwright] [2 :etaoin] [3 :playwright]]]
            (let [r (costume/connect-costume! :alice {:adapter adapter})]
              (is (= adapter (:adapter r)))
              (is (logged-in? (:browser r) base) (str "hop " hop " (" adapter "): still logged in"))))
          (is (= [:playwright] (mapv :adapter (costume/custody-snapshot))) "one wearer held: the last")
          (release-repl-wearer! :alice)
          (is (= :closed (:status (stop-costume! :alice)))))
        (finally (stop) (fs/delete-tree dir))))))

;; -----------------------------------------------------------------------------
;; 3. A Playwright costume worn through a real run; the hand refusal;
;;    --take-costume; a run's own launch is worn without asking
;; -----------------------------------------------------------------------------

(deftest a-playwright-costume-worn-through-a-run
  (if-not both?
    (is true "live tests need both backends")
    (let [{:keys [base stop]} (start-app!)
          dir (temp-project! :playwright base)]
      (try
        (in-project dir
          (costume/init-costume! :alice {:extra-args (headless-args) :opened-via "sl costume init"})
          (let [wd (:browser (costume/connect-costume! :alice))]
            (bp/open-to! wd (str base "/login"))
            (bp/fill! wd {:q {:id "username"}} "alice")
            (bp/fill! wd {:q {:id "password"}} "secret1")
            (bp/click! wd {:q {:css "button[type='submit']"}})
            (Thread/sleep 500))
          (release-repl-wearer! :alice))
        (testing "a run refuses the hand-opened costume, naming the flag"
          (let [{:keys [result out err]} (run-project dir)]
            (is (not= 0 (:exit-code result)))
            (is (str/includes? (str out err) "is open by hand (sl costume init"))
            (is (str/includes? (str out err) "--take-costume alice"))))
        (testing "--take-costume: Playwright wears the logged-in costume through the run"
          (let [{:keys [result out err]} (run-project dir :take-costumes #{:alice})]
            (is (= 0 (:exit-code result)) (str out err))
            (in-project dir
              (is (nil? (custody/read-lock :alice)) "the run released its lock")
              (is (= :hand (get-in (wardrobe/load-costume-meta :alice) [:open-for :by])) "still :hand"))))
        (testing "closed, then a run launches it itself and wears it with no flag"
          (in-project dir (is (= :closed (:status (stop-costume! :alice)))))
          (spit (str dir "/sl/features/wear.feature")
                (str "Feature: wearing a costume\n\n  Scenario: the login page\n"
                     "    When :user/alice opens the browser to '" base "/login'\n"
                     "    Then :user/alice should see 'Login'\n"))
          (let [{:keys [result out err]} (run-project dir)]
            (is (= 0 (:exit-code result)) (str out err)))
          (in-project dir
            (is (= :run (get-in (wardrobe/load-costume-meta :alice) [:open-for :by])))
            (let [{:keys [result out err]} (run-project dir)]
              (is (= 0 (:exit-code result)) (str "a second run wears a run-opened costume: " out err)))
            (is (= :closed (:status (stop-costume! :alice))))))
        (finally (stop) (fs/delete-tree dir))))))

;; -----------------------------------------------------------------------------
;; 4. Close keeps persistent cookies and localStorage; a session cookie goes
;;    (P1, the converse: init, log in, close, run logs a session-cookie app out)
;; -----------------------------------------------------------------------------

(deftest close-keeps-persistent-state-and-loses-a-session-cookie
  (if-not e2e/live?
    (is true "live WebDriver tests disabled")
    (let [{:keys [base stop]} (start-app!)
          dir (temp-project! :etaoin base)]
      (try
        (in-project dir
          (costume/init-costume! :alice {:extra-args (headless-args)})
          (let [r (session/connect-to-existing! {:port (:debug-port (wardrobe/load-costume-meta :alice))
                                                 :path-driver (user-config/resolve-chromedriver-path {})})
                d (:etaoin-driver r)]
            (try
              (eta/go d (str base "/login"))
              (eta/fill d {:id "username"} "alice")
              (eta/fill d {:id "password"} "secret1")
              (eta/click d {:css "button[type='submit']"})
              (Thread/sleep 500)
              (eta/js-execute d "localStorage.setItem('probe','kept'); document.cookie = 'persist=1; max-age=3600; path=/';")
              (eta/go d (str base "/dashboard"))
              (is (str/includes? (eta/get-element-text d {:css "body"}) "Welcome, alice") "logged in before the close")
              (finally (session/quit-driver! d))))
          (is (= :closed (:status (costume/close-costume! :alice))))
          (is (= :launched (:status (costume/launch-costume! :alice))))
          (let [r (session/connect-to-existing! {:port (:debug-port (wardrobe/load-costume-meta :alice))
                                                 :path-driver (user-config/resolve-chromedriver-path {})})
                d (:etaoin-driver r)]
            (try
              (eta/go d (str base "/dashboard"))
              (Thread/sleep 300)
              (is (not (str/includes? (str (eta/get-element-text d {:css "body"})) "Welcome, alice"))
                  "the session cookie did not survive the close: logged out")
              (is (= "kept" (eta/js-execute d "return localStorage.getItem('probe');")) "localStorage kept")
              (is (str/includes? (str (eta/js-execute d "return document.cookie;")) "persist=1") "the persistent cookie kept")
              (finally (session/quit-driver! d))))
          (is (= :closed (:status (stop-costume! :alice)))))
        (finally (stop) (fs/delete-tree dir))))))

;; -----------------------------------------------------------------------------
;; 4b. Hand-over keeps a session-cookie login; a run wears it with no flag
;;     (Chair ruling 2026-11-19, "Yes hand-over, in 058")
;; -----------------------------------------------------------------------------

(deftest hand-over-keeps-a-session-cookie-and-a-run-wears-it-without-a-flag
  (if-not both?
    (is true "live tests need both backends")
    (let [{:keys [base stop]} (start-app!)
          dir (temp-project! :playwright base)]
      (try
        (in-project dir
          (costume/init-costume! :alice {:extra-args (headless-args) :opened-via "sl costume init"})
          (let [r (session/connect-to-existing! {:port (:debug-port (wardrobe/load-costume-meta :alice))
                                                 :path-driver (user-config/resolve-chromedriver-path {})})
                d (:etaoin-driver r)]
            (try
              (eta/go d (str base "/login"))
              (eta/fill d {:id "username"} "alice")
              (eta/fill d {:id "password"} "secret1")
              (eta/click d {:css "button[type='submit']"})
              (Thread/sleep 500)
              (eta/go d (str base "/dashboard"))
              (is (str/includes? (eta/get-element-text d {:css "body"}) "Welcome, alice") "logged in before the hand-over")
              (finally (session/quit-driver! d)))))
        (let [pid (in-project dir (:chrome-pid (wardrobe/load-costume-meta :alice)))]
          (testing "hand-over: only custody changes"
            (in-project dir
              (is (= :handed-over (:status (costume/hand-over-costume! :alice {:via "sl costume hand-over"}))))
              (is (= :handed-over (get-in (wardrobe/load-costume-meta :alice) [:open-for :by])))
              (is (custody/process-alive? pid) "the browser stays open")))
          (testing "a run wears it with no --take-costume, still logged in on a session cookie"
            (let [{:keys [result out err]} (run-project dir)]
              (is (= 0 (:exit-code result)) (str out err)))
            (in-project dir
              (let [m (wardrobe/load-costume-meta :alice)]
                (is (= pid (:chrome-pid m)) "the same Chrome: not relaunched")
                (is (= :handed-over (get-in m [:open-for :by]))))
              (is (nil? (custody/read-lock :alice)) "the run released its lock")
              (is (= :closed (:status (stop-costume! :alice)))))))
        (finally (stop) (fs/delete-tree dir))))))

;; -----------------------------------------------------------------------------
;; 5. The worn-by lock across two processes
;; -----------------------------------------------------------------------------

(deftest a-second-process-cannot-wear-a-costume-a-live-run-wears
  (if-not e2e/live?
    (is true "live WebDriver tests disabled")
    (let [{:keys [base stop]} (start-app!)
          dir (temp-project! :etaoin base)]
      (try
        (in-project dir
          (costume/init-costume! :alice {:extra-args (headless-args)})
          (is (= :closed (:status (costume/close-costume! :alice))) "closed, so a run may wear it")
          (let [c (child! (str "(require 'shiftlefter.costume 'shiftlefter.costume.custody 'shiftlefter.costume.wardrobe 'shiftlefter.project-context)"
                               "(binding [shiftlefter.costume.wardrobe/*project-context* (shiftlefter.project-context/resolve {:invocation-root " (pr-str dir) "})]"
                               "  (shiftlefter.costume.custody/begin-run! \"child-run\" #{})"
                               "  (prn (:status (shiftlefter.costume/connect-costume! :alice)))"
                               print-descendants
                               "  (println \"READY\") (flush) (Thread/sleep 600000))"))
                lines (read-until! c "READY")]
            (try
              (is (some #(= ":connected" %) lines) (str lines))
              (custody/begin-run! "parent-run" #{})
              (try
                (let [r (costume/connect-costume! :alice)]
                  (is (= :costume/worn-by-another (get-in r [:error :type])))
                  (is (str/includes? (str (get-in r [:error :message])) "run child-run")))
                (finally (custody/end-run!)))
              (finally (kill-child! c lines)))
            (testing "the dead child's lock is taken over"
              (custody/begin-run! "parent-run-2" #{})
              (try
                (let [r (binding [*err* (java.io.StringWriter.)] (costume/connect-costume! :alice))]
                  (is (= :connected (:status r))))
                (finally (custody/end-run!))))
            (release-repl-wearer! :alice)
            (is (= :closed (:status (stop-costume! :alice))))))
        (finally (stop) (fs/delete-tree dir))))))

;; -----------------------------------------------------------------------------
;; 6. Phase 0 as a regression test: nothing a Playwright wear sets is left
;;    behind after the wearing JVM is killed (Tower step 3 GO)
;; -----------------------------------------------------------------------------

(deftest nothing-a-killed-playwright-wear-set-carries-into-the-next-wear
  (if-not both?
    (is true "live tests need both backends")
    (let [{:keys [base stop]} (start-app!)
          dir (temp-project! :etaoin base)]
      (try
        (in-project dir
          (costume/init-costume! :alice {:extra-args (headless-args)})
          (let [port (:debug-port (wardrobe/load-costume-meta :alice))
                wd-before (wd-read port base)
                pw-before (pw-read port base)
                artifacts-before (artifacts-dirs)
                scheme (if (:dark wd-before) "LIGHT" "DARK")
                c (child! (str "(require '[shiftlefter.webdriver.playwright.browser :as pwb] 'clojure.java.shell 'clojure.string)"
                               "(let [b (pwb/connect-playwright-over-cdp {:endpoint \"http://127.0.0.1:" port "\"})"
                               "      page (pwb/page-of b) ctx (.context page)]"
                               "  (.navigate page " (pr-str (str base "/page")) ")"
                               "  (.setViewportSize page 1024 700)"
                               "  (.emulateMedia page (-> (com.microsoft.playwright.Page$EmulateMediaOptions.)"
                               "     (.setColorScheme com.microsoft.playwright.options.ColorScheme/" scheme ")"
                               "     (.setReducedMotion com.microsoft.playwright.options.ReducedMotion/REDUCE)"
                               "     (.setForcedColors com.microsoft.playwright.options.ForcedColors/ACTIVE)"
                               "     (.setMedia com.microsoft.playwright.options.Media/PRINT)))"
                               "  (.setExtraHTTPHeaders ctx {\"X-Probe\" \"1\"})"
                               "  (.addInitScript ctx \"window.__probe = 1\")"
                               "  (.setFixedTime (.clock page) \"2001-01-01T00:00:00Z\")"
                               "  (.navigate page " (pr-str (str base "/page")) ")"
                               "  (.setOffline ctx true)"
                               "  (println \"SET\" (.evaluate page \"innerWidth + 'x' + innerHeight + ' ' + navigator.onLine + ' ' + window.__probe\"))"
                               print-driver-dir
                               print-descendants
                               "  (println \"READY\") (flush) (Thread/sleep 600000))"))
                lines (read-until! c "READY")
                driver-dir (driver-dir-line lines)]
            (is (some #(= "SET 1024x700 false 1" %) lines) (str "the child set everything: " lines))
            (kill-child! c lines)
            (Thread/sleep 2000)
            (try
              (is (= wd-before (wd-read port base)) "WebDriver reads its baseline after the killed wear")
              (is (= pw-before (pw-read port base)) "Playwright reads its baseline after the killed wear")
              (finally
                (remove-recorded-driver-dir! driver-dir)
                (rmdir-new-empty-artifacts! artifacts-before))))
          (is (= :closed (:status (stop-costume! :alice)))))
        (finally (stop) (fs/delete-tree dir))))))

;; -----------------------------------------------------------------------------
;; 7. Nested collection members on a Playwright-worn costume (sl-xfmn, Warden
;;    pass 3 finding A01). The :current members tests on a LAUNCHED browser
;;    live in shiftlefter.webdriver.current-members-e2e-test; this is the
;;    attach half, which needs a costume.
;; -----------------------------------------------------------------------------

(defn- pruned-reads
  "Through `b`: the three posts as members, member 1's text, and a click on
   member 3's author found inside member 3 (a pruned query at element scope)."
  [b base path]
  (let [post {:q {:css "article.post"}}]
    (bp/open-to! b (str base path))
    (let [posts (bp/query-all-pruned b :document post [post])
          [author & more] (bp/query-all-pruned b (nth posts 2) {:q {:css ".author"}} [post])]
      (bp/click! b author)
      {:count (count posts)
       :first-text (bp/get-text b (first posts))
       :authors-in-3 (inc (count more))
       :clicked (bp/get-text b {:q {:id "clicked"}})})))

(def ^:private expected-reads {:count 3 :first-text "a1" :authors-in-3 1 :clicked "a3"})

(deftest nested-members-on-a-playwright-worn-costume
  (if-not both?
    (is true "live tests need both backends")
    (let [{:keys [base stop]} (start-app!)
          dir (temp-project! :playwright base)]
      (try
        (in-project dir
          (costume/init-costume! :alice {:extra-args (headless-args)})
          (let [port (:debug-port (wardrobe/load-costume-meta :alice))
                attach (fn [members]
                         (pwb/connect-playwright-over-cdp (cond-> {:endpoint (str "http://127.0.0.1:" port)}
                                                           members (assoc :members members))))
                reads (fn [b path]
                        (try (pruned-reads b base path)
                             (catch Exception e {:threw (ex-message e)})))]
            (testing "the default :current: members found, read and clicked on the costume's own context"
              (let [b (attach nil)]
                (try
                  (is (= expected-reads (reads b "/posts")))
                  (is (= expected-reads (reads b "/posts2"))
                      "a page opened after the attach answers too: the engine is on the context")
                  (finally (pwb/close-playwright-browser b)))))
            (testing "a second attach to the same Chrome (every run attaches afresh) registers again"
              (let [b (attach nil)]
                (try
                  (is (= expected-reads (reads b "/posts")))
                  (finally (pwb/close-playwright-browser b)))))
            (testing "control: :found on the attach"
              (let [b (attach :found)]
                (try
                  (is (= expected-reads (reads b "/posts")))
                  (finally (pwb/close-playwright-browser b))))))
          (is (= :closed (:status (stop-costume! :alice)))))
        (finally (stop) (fs/delete-tree dir))))))
