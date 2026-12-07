(ns ^:e2e shiftlefter.webdriver.playwright.window-by-address-live-e2e-test
  "sl-9cjbd, live: an attached app with several windows. A plain headless
   Chrome, started here with --remote-debugging-port, stands in for an
   Electron app; its page opens two more windows itself (a panel and a
   feed), each the same document at a different fragment route with the
   same title, as such an app's windows are.

   Proof, through the `:cdp-endpoint` config key and the two new steps:
   - with several windows open and none chosen, a step is refused with the
     open addresses and the step to write, and touches no window;
   - a Background switch by `contains`, and a switch by regex, land on the
     named window;
   - a window that opens a moment after the step starts is waited for;
   - a window the app closes and makes again keeps working with no second
     switch step;
   - a rule nothing fits, and one several windows fit, fail at the deadline
     with every open window's address.

   The only process stopped here is the one this test started
   (`test-helpers.own-chrome`). Popup blocking is off in this Chrome so the
   page may open its windows from a timer. Gated on
   SHIFTLEFTER_LIVE_PLAYWRIGHT=1."
  (:require [babashka.fs :as fs]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [org.httpkit.server :as http]
            [shiftlefter.examples.e2e-helpers :as e2e]
            [shiftlefter.runner.core :as rc]
            [shiftlefter.test-helpers.own-chrome :as own-chrome]))

(def ^:private panel-route "#/overlay/devices/7/panel")

(def ^:private app-html
  "One document for every window. The main window (route `#/`, no opener)
   opens the panel and the feed when it loads. `open-late` opens a fourth
   window 800 ms after the click. `remake`, clicked in the panel, has the
   main window close the panel 50 ms later and open it again 700 ms after
   that: a new window at the same address, its count back at 0."
  (str "<html><head><title>the app</title></head><body>"
       "<p>route: <span id='route'></span></p>"
       "<button id='inc' onclick=\"n.textContent = Number(n.textContent) + 1\">add one</button>"
       "<p>count: <span id='n'>0</span></p>"
       "<button id='open-late' onclick=\"setTimeout(() => window.open('#/late'), 800)\">open late</button>"
       "<button id='remake' onclick=\"window.opener.remakePanel()\">remake</button>"
       "<script>"
       "document.getElementById('route').textContent = location.hash;"
       "var panelWin = null;"
       "window.remakePanel = () => { setTimeout(() => { panelWin.close();"
       " setTimeout(() => { panelWin = window.open('" panel-route "'); }, 700); }, 50); };"
       "if (location.hash === '#/' && !window.opener) {"
       " panelWin = window.open('" panel-route "'); window.open('#/command-feed'); }"
       "</script></body></html>"))

(defn- start-app! []
  (let [port (own-chrome/free-port)
        stop (http/run-server (fn [_] {:status 200 :headers {"Content-Type" "text/html"} :body app-html})
                              {:ip "127.0.0.1" :port port})]
    {:base (str "http://127.0.0.1:" port "/app") :stop stop}))

(def ^:private guess-feature
  (str "Feature: no window chosen\n\n"
       "  Scenario: a click with three windows open\n"
       "    When :user/alice clicks {:id \"inc\"}\n"))

(def ^:private windows-feature
  (str "Feature: an app with several windows\n\n"
       "  Background:\n"
       "    When :user/alice switches to the window whose address contains '/panel'\n\n"
       "  Scenario: the panel, by contains\n"
       "    Then :user/alice should see {:id \"route\"} with text '" panel-route "'\n\n"
       "  Scenario: the main window, by a regex\n"
       "    When :user/alice switches to the window whose address matches /#\\/$/\n"
       "    Then :user/alice should see {:id \"route\"} with text '#/'\n"
       "    And :user/alice should see {:id \"n\"} with text '0'\n\n"
       "  Scenario: a window that opens a moment later is waited for\n"
       "    When :user/alice switches to the window whose address matches /#\\/$/\n"
       "    And :user/alice clicks {:id \"open-late\"}\n"
       "    And :user/alice switches to the window whose address contains '/late'\n"
       "    Then :user/alice should see {:id \"route\"} with text '#/late'\n\n"
       "  Scenario: a window the app closes and makes again keeps working\n"
       "    When :user/alice clicks {:id \"inc\"}\n"
       "    Then :user/alice should see {:id \"n\"} with text '1'\n"
       "    When :user/alice clicks {:id \"remake\"}\n"
       "    Then :user/alice should see {:id \"n\"} with text '0'\n"
       "    And :user/alice should see {:id \"route\"} with text '" panel-route "'\n"))

(def ^:private misses-feature
  (str "Feature: rules that do not name one window\n\n"
       "  Scenario: nothing fits\n"
       "    When :user/alice switches to the window whose address contains '/nowhere'\n\n"
       "  Scenario: several fit\n"
       "    When :user/alice switches to the window whose address matches /#\\//\n"))

(defn- temp-project!
  "A temp project whose one interface attaches to `endpoint`."
  [endpoint]
  (let [dir (str (fs/create-temp-dir {:prefix "sl-window-by-address-"}))
        sl (fs/path dir "sl")]
    (fs/create-dirs (fs/path sl "glossary"))
    (doseq [[folder text] [["guess" guess-feature] ["windows" windows-feature] ["misses" misses-feature]]]
      (fs/create-dirs (fs/path sl folder))
      (spit (str (fs/path sl folder (str folder ".feature"))) text))
    (spit (str (fs/path sl "shiftlefter.edn"))
          (pr-str {:interfaces {:app {:type :web :adapter :playwright
                                      :config {:cdp-endpoint endpoint}}}}))
    (spit (str (fs/path sl "glossary" "subjects.edn"))
          (pr-str {:subjects {:user {:desc "a user" :instances [{:id :alice}]}}}))
    dir))

(defn- run-project [dir folder]
  (let [out (java.io.StringWriter.) err (java.io.StringWriter.)
        result (binding [*out* out *err* err]
                 (rc/execute! {:paths [(str dir "/sl/" folder "/")]
                               :config-path (str dir "/sl/shiftlefter.edn")
                               :no-color true :results-dir? false}))]
    {:result result :said (str out "\n" err)}))

(deftest ^:e2e an-attached-app-with-several-windows-is-driven-by-address
  (if-not e2e/live-playwright?
    (is true "skipped — SHIFTLEFTER_LIVE_PLAYWRIGHT not set")
    (let [{:keys [base stop]} (start-app!)
          {:keys [^Process process port] :as chrome} (own-chrome/start! (str base "#/")
                                                                           ["--disable-popup-blocking"])
          pages (fn [] (filter #(= "page" (:type %)) (own-chrome/cdp-get port "/json/list")))
          routes (fn [] (sort (map #(subs (:url %) (count base)) (pages))))]
      (try
        (is (some? (own-chrome/wait-for 20000 #(own-chrome/cdp-get port "/json/version")))
            "the Chrome this test started answers on its debug port")
        (is (= ["#/" "#/command-feed" panel-route]
               (own-chrome/wait-for 10000 #(when (= 3 (count (pages))) (routes))))
            "the app opened its panel and its feed: three windows")
        (is (apply = (map :title (pages))) "all with one title")
        (let [dir (temp-project! (str "http://127.0.0.1:" port))]
          (try
            (testing "no window chosen: refused, with the addresses and the step to write"
              (let [{:keys [result said]} (run-project dir "guess")]
                (is (= 1 (get-in result [:counts :failed])) said)
                (is (str/includes? said "the app has 3 windows open: ") said)
                (is (every? #(str/includes? said (str base %)) ["#/" "#/command-feed" panel-route]) said)
                (is (str/includes? said "say which with 'switches to the window whose address contains ...'")
                    said)))
            (testing "by contains, by regex, a window waited for, a window made again"
              (let [{:keys [result said]} (run-project dir "windows")]
                (is (= 0 (:exit-code result)) said)
                (is (= 4 (get-in result [:counts :passed])) said)))
            (testing "the app is still up, with the late window and a panel"
              (is (.isAlive process))
              (is (= ["#/" "#/command-feed" "#/late" panel-route] (routes))))
            (testing "a rule that names no window, and one that names several, fail with the addresses"
              (let [{:keys [result said]} (run-project dir "misses")]
                (is (= 2 (get-in result [:counts :failed])) said)
                (is (str/includes? said "no open window's address contains '/nowhere'; open windows: ") said)
                (is (str/includes? said "4 open windows have an address that matches /#\\//") said)
                (is (str/includes? said "make the rule narrower") said)
                (is (str/includes? said (str base "#/late")) said)))
            (testing "and it outlives the failing runs"
              (is (.isAlive process))
              (is (= 4 (count (pages)))))
            (finally (fs/delete-tree dir))))
        (finally
          (own-chrome/stop! chrome)
          (stop))))))
