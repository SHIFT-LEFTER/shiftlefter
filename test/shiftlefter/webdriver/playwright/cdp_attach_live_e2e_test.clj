(ns ^:e2e shiftlefter.webdriver.playwright.cdp-attach-live-e2e-test
  "sl-xh38, live: an interface whose :config has `:cdp-endpoint` attaches
   to a browser that is ALREADY RUNNING instead of launching one. A plain
   headless Chrome, started here with --remote-debugging-port, stands in
   for an Electron app (there is no Electron binary in the repo; the
   mechanism, connectOverCDP on the default context, is the same).

   Proof: a two-scenario feature runs through the config key with no
   \"opens the browser to\" step; the second scenario sees what the first
   left on the page (each scenario connects and disconnects, the app stays
   up, nothing reloads); and after the run the Chrome this test started is
   still alive with its page still open.

   The only process stopped here is the one this test started
   (`test-helpers.own-chrome`). Gated on SHIFTLEFTER_LIVE_PLAYWRIGHT=1."
  (:require [babashka.fs :as fs]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [org.httpkit.server :as http]
            [shiftlefter.examples.e2e-helpers :as e2e]
            [shiftlefter.runner.core :as rc]
            [shiftlefter.test-helpers.own-chrome :as own-chrome]))

(def ^:private counter-html
  "A page that keeps its state in the page: each click adds one."
  (str "<html><head><title>counter</title></head><body>"
       "<button id='inc' onclick=\"n.textContent = Number(n.textContent) + 1\">add one</button>"
       "<p>count: <span id='n'>0</span></p>"
       "</body></html>"))

(defn- start-app! []
  (let [port (own-chrome/free-port)
        stop (http/run-server (fn [_] {:status 200 :headers {"Content-Type" "text/html"} :body counter-html})
                              {:ip "127.0.0.1" :port port})]
    {:url (str "http://127.0.0.1:" port "/counter") :stop stop}))

(defn- temp-project!
  "A temp project whose one interface attaches to `endpoint`, with two
   scenarios that never open a page themselves."
  [endpoint]
  (let [dir (str (fs/create-temp-dir {:prefix "sl-cdp-attach-"}))
        sl (fs/path dir "sl")]
    (fs/create-dirs (fs/path sl "features"))
    (fs/create-dirs (fs/path sl "glossary"))
    (spit (str (fs/path sl "shiftlefter.edn"))
          (pr-str {:interfaces {:app {:type :web :adapter :playwright
                                      :config {:cdp-endpoint endpoint}}}}))
    (spit (str (fs/path sl "glossary" "subjects.edn"))
          (pr-str {:subjects {:user {:desc "a user" :instances [{:id :alice}]}}}))
    (spit (str (fs/path sl "features" "attach.feature"))
          (str "Feature: attaching to an app that is already running\n\n"
               "  Scenario: the first click\n"
               "    When :user/alice clicks {:id \"inc\"}\n"
               "    Then :user/alice should see {:id \"n\"} with text '1'\n\n"
               "  Scenario: the app kept what the first scenario left\n"
               "    When :user/alice clicks {:id \"inc\"}\n"
               "    Then :user/alice should see {:id \"n\"} with text '2'\n"))
    dir))

(defn- run-project [dir & {:as more}]
  (let [out (java.io.StringWriter.) err (java.io.StringWriter.)
        result (binding [*out* out *err* err]
                 (rc/execute! (merge {:paths [(str dir "/sl/features/")]
                                      :config-path (str dir "/sl/shiftlefter.edn")
                                      :no-color true :results-dir? false}
                                     more)))]
    {:result result :out (str out) :err (str err)}))

(deftest ^:e2e a-run-attaches-to-a-running-chrome-and-leaves-it-running
  (if-not e2e/live-playwright?
    (is true "skipped — SHIFTLEFTER_LIVE_PLAYWRIGHT not set")
    (let [{:keys [url stop]} (start-app!)
          {:keys [^Process process port] :as chrome} (own-chrome/start! url)
          counter-pages (fn [] (filter #(and (= "page" (:type %)) (= url (:url %)))
                                       (own-chrome/cdp-get port "/json/list")))]
      (try
        (is (some? (own-chrome/wait-for 20000 #(own-chrome/cdp-get port "/json/version")))
            "the Chrome this test started answers on its debug port")
        (is (seq (own-chrome/wait-for 10000 #(seq (counter-pages)))) "and shows the counter page")
        (let [dir (temp-project! (str "http://127.0.0.1:" port))]
          (try
            (testing "serial, the default"
              (let [{:keys [result out err]} (run-project dir)]
                (is (= 0 (:exit-code result)) (str out "\n" err))
                (is (= 2 (get-in result [:counts :passed])) (str out "\n" err))))
            (testing "the app is still up: same process, same page, the count the run left"
              (is (.isAlive process))
              (is (= 1 (count (counter-pages)))
                  "one counter page: no scenario opened another or closed this one"))
            (testing "asked for four at once, the scenarios still run one at a time"
              ;; The page already counts 2, so this run's own expectations
              ;; (1, then 2) fail; what is read here is the scheduling
              ;; notice, and that the app outlives a failing run too.
              (let [{:keys [err]} (run-project dir :max-parallel 4)]
                (is (str/includes? err "2 scenario(s) auto-serialized: 0 costume, 2 cdp-attach")
                    err)
                (is (.isAlive process))
                (is (= 1 (count (counter-pages))))))
            (finally (fs/delete-tree dir))))
        (finally
          (own-chrome/stop! chrome)
          (stop))))))

;; -----------------------------------------------------------------------------
;; sl-h1qit: the app keeps its own color scheme while a run is attached
;; -----------------------------------------------------------------------------

(def ^:private scheme-html
  "A page that says which color scheme it sees, and tells the server each
   time that changes, with the page's own clock (ms since it loaded)."
  (str "<html><head><title>scheme</title></head><body>"
       "<p>scheme: <span id='scheme'></span></p>"
       "<script>"
       "const q = matchMedia('(prefers-color-scheme: dark)');"
       "const say = () => { const v = q.matches ? 'dark' : 'light';"
       " document.getElementById('scheme').textContent = v;"
       " fetch('/saw?' + v + '&' + Math.round(performance.now())); };"
       "say(); q.addEventListener('change', say);"
       "</script></body></html>"))

(defn- start-scheme-app!
  "Serves the scheme page; `seen` collects [scheme ms] in the order told."
  [seen]
  (let [port (own-chrome/free-port)
        stop (http/run-server
              (fn [{:keys [uri query-string]}]
                (if (= "/saw" uri)
                  (let [[scheme ms] (str/split (str query-string) #"&")]
                    (swap! seen conj [scheme (parse-long ms)])
                    {:status 204})
                  {:status 200 :headers {"Content-Type" "text/html"} :body scheme-html}))
              {:ip "127.0.0.1" :port port})]
    {:url (str "http://127.0.0.1:" port "/scheme") :stop stop}))

(defn- scheme-project! [endpoint]
  (let [dir (str (fs/create-temp-dir {:prefix "sl-cdp-attach-scheme-"}))
        sl (fs/path dir "sl")]
    (fs/create-dirs (fs/path sl "features"))
    (fs/create-dirs (fs/path sl "glossary"))
    (spit (str (fs/path sl "shiftlefter.edn"))
          (pr-str {:interfaces {:app {:type :web :adapter :playwright
                                      :config {:cdp-endpoint endpoint}}}}))
    (spit (str (fs/path sl "glossary" "subjects.edn"))
          (pr-str {:subjects {:user {:desc "a user" :instances [{:id :alice}]}}}))
    (spit (str (fs/path sl "features" "scheme.feature"))
          (str "Feature: an attached app keeps its own color scheme\n\n"
               "  Scenario: the first connect\n"
               "    Then :user/alice should see {:id \"scheme\"} with text 'dark'\n\n"
               "  Scenario: the second connect\n"
               "    Then :user/alice should see {:id \"scheme\"} with text 'dark'\n"))
    dir))

(deftest ^:e2e an-attached-dark-app-stays-dark
  (if-not e2e/live-playwright?
    (is true "skipped — SHIFTLEFTER_LIVE_PLAYWRIGHT not set")
    (let [seen (atom [])
          {:keys [url stop]} (start-scheme-app! seen)
          {:keys [^Process process port] :as chrome}
          (own-chrome/start! url ["--force-dark-mode" "--blink-settings=preferredColorScheme=0"])]
      (try
        (is (some? (own-chrome/wait-for 20000 #(own-chrome/cdp-get port "/json/version"))))
        (is (= "dark" (first (own-chrome/wait-for 10000 #(first @seen))))
            "the premise: this Chrome's own color scheme is dark before anything attaches")
        (let [dir (scheme-project! (str "http://127.0.0.1:" port))]
          (try
            (let [{:keys [result out err]} (run-project dir)]
              (is (= 0 (:exit-code result)) (str out "\n" err))
              (is (= 2 (get-in result [:counts :passed])) (str out "\n" err)))
            (Thread/sleep 500)
            ;; The measurement the bead asks for: every change the page saw.
            ;; A light entry between two darks is the flash at a connect.
            (println "sl-h1qit color-scheme changes seen by the page [scheme ms-since-load]:" (pr-str @seen))
            (is (= "dark" (first (peek @seen))) "dark after the run")
            (is (.isAlive process))
            (finally (fs/delete-tree dir))))
        (finally
          (own-chrome/stop! chrome)
          (stop))))))

