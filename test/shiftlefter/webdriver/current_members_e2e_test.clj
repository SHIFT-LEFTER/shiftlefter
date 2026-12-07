(ns shiftlefter.webdriver.current-members-e2e-test
  "Live (sl-x7rw): what only a real Playwright and a real browser can show
   about `:members :current`, where a pruned collection is ONE Locator resolved
   by our registered selector engine and a member is its n-th item.

   - the engine is registered under `:current` only, and two `:current` browsers
     in one process do not collide;
   - where the engine reaches: after a navigation and a reload, in a second
     context, in a tab the page opens, inside an iframe;
   - a selector the browser cannot parse is the SAME error on `:found`,
     `:current` and WebDriver, as candidate and as boundary;
   - the number of members is fixed when the hop runs;
   - a scope that has gone is an absent element after the step's budget,
     never a stale error;
   - the identity read (role and name) works on a `:current` member; a
     snapshot member can only answer `:unverified`.

   The pruning rule itself, and what a member is when the page changes, are
   executed without a browser in browser/prune_kernel_test.clj; the
   staleness table for both modes is webdriver/stale_member_e2e_test.clj;
   the seventeen operations on a member are
   webdriver/pruned_member_ops_e2e_test.clj (both modes). Every browser
   here is LAUNCHED; the engine on a costume's CDP attach (registered after
   the connect, sl-xfmn) is tested in costume/costume_live_e2e_test.clj §7.

   Gates: SHIFTLEFTER_LIVE_PLAYWRIGHT=1 (and SHIFTLEFTER_LIVE_WEBDRIVER=1
   for the three-way error comparison). Headless. The page is served by a
   handler in this file."
  (:require [shiftlefter.webdriver.playwright.browser :as pw-browser]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.adapters.etaoin :as eta-adapter]
            [shiftlefter.adapters.playwright :as pw-adapter]
            [shiftlefter.browser.errors :as browser-errors]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.browser.prune :as prune]
            [shiftlefter.demo.fixture.server :as srv]
            [shiftlefter.examples.e2e-helpers :as h]))

(def ^:private posts 5)

(def ^:private page-html
  (str
   "<!doctype html><html><head><title>Thread</title></head><body>"
   "<div data-testid='thread'>"
   (str/join
    (for [i (range 1 (inc posts))]
      (str "<article data-testid='post' id='p" i "'>"
           "<span data-testid='author'>Author " i "</span>"
           "<button data-testid='like'>Like " i "</button>"
           "<article data-testid='post'><span data-testid='author'>Quoted " i "</span>"
           "<button data-testid='like'>Like quoted " i "</button></article>"
           "</article>")))
   "</div></body></html>"))

(def ^:private post {:q {:css "article[data-testid='post']"}})
(def ^:private author {:q {:testid "author"}})
(def ^:private like {:q {:css "[data-testid='like']"}})

(defn- with-page
  "Serve the page; call `(f url)`."
  [f]
  (let [{:keys [server port]} (srv/start-server
                               (fn [_] {:status 200
                                        :headers {"Content-Type" "text/html; charset=utf-8"}
                                        :body page-html}))]
    (try (f (str "http://127.0.0.1:" port "/"))
         (finally (srv/stop-server server)))))

(defn- with-playwright [members f]
  (let [c (:ok (pw-adapter/create-browser {:headless true :members members}))]
    (try (f (:browser c))
         (finally (pw-adapter/close-browser c)))))

(defn- own-posts [browser] (bp/query-all-pruned browser :document post [post]))

(defn- authors-of [browser members]
  (mapv #(bp/get-text browser (first (bp/query-all-pruned browser % author [post]))) members))

(def ^:private posts-selector
  (let [[c b] (prune/script-args post [post])] (prune/engine-selector c b)))

(def ^:private authors-selector
  (let [[c b] (prune/script-args author [post])] (prune/engine-selector c b)))

(defn- raw-authors
  "Through Playwright alone: each own post's own author, under `root` (a
   Page or a FrameLocator)."
  [root]
  (let [coll (.locator root ^String posts-selector)]
    (mapv #(.innerText (.locator (.nth coll (int %)) ^String authors-selector)) (range (.count coll)))))

(def ^:private all-authors (mapv #(str "Author " %) (range 1 (inc posts))))

;; -----------------------------------------------------------------------------

(deftest ^:e2e the-engine-is-registered-under-current-only-and-per-browser
  (if-not h/live-playwright?
    (is true "skipped: SHIFTLEFTER_LIVE_PLAYWRIGHT unset")
    (with-page
      (fn [url]
        (testing "two :current browsers alive at once in one process: each registered its own engine"
          (with-playwright :current
            (fn [a]
              (with-playwright :current
                (fn [b]
                  (bp/open-to! a url) (bp/open-to! b url)
                  (is (= all-authors (authors-of a (own-posts a))))
                  (is (= all-authors (authors-of b (own-posts b)))))))))
        (testing "a :found browser has no such engine: nothing was registered"
          (with-playwright :found
            (fn [f]
              (bp/open-to! f url)
              (is (false? (:prune-engine? (:pw-context f))))
              (is (thrown? Exception (.count (.locator (pw-browser/page-of f) ^String posts-selector))))
              (is (= all-authors (authors-of f (own-posts f))) "and it prunes as it always did"))))))))

(deftest ^:e2e the-engine-reaches-every-page-of-the-browser
  (if-not h/live-playwright?
    (is true "skipped: SHIFTLEFTER_LIVE_PLAYWRIGHT unset")
    (with-page
      (fn [url]
        (with-playwright :current
          (fn [browser]
            (let [page (pw-browser/page-of browser)]
              (bp/open-to! browser url)
              (let [found-before (first (bp/query-all-pruned browser (nth (own-posts browser) 2) author [post]))]
                (testing "a hop after a navigation"
                  (bp/open-to! browser (str url "again"))
                  (is (= all-authors (authors-of browser (own-posts browser)))))
                (testing "a member found before a reload, used after it: still the third post's author"
                  (bp/refresh! browser)
                  (is (= "Author 3" (bp/get-text browser found-before)))))
              (testing "a second context made later in the same browser"
                (let [ctx (.newContext (:browser (:pw-context browser)))
                      p2 (.newPage ctx)]
                  (try (.navigate p2 url)
                       (is (= all-authors (raw-authors p2)))
                       (finally (.close ctx)))))
              (testing "a tab the page opens"
                (let [popup (.waitForPopup page (fn [] (.evaluate page (str "() => { window.open('" url "popup') }"))))]
                  (.waitForLoadState popup)
                  (is (= all-authors (raw-authors popup)))
                  (.close popup)))
              (testing "inside an iframe"
                (.evaluate page (str "() => { const f = document.createElement('iframe'); f.id = 'f'; f.src = '" url "framed'; document.body.appendChild(f); }"))
                (is (= all-authors (raw-authors (.frameLocator page "#f"))))))))))))

(defn- pruned-error [browser candidate boundaries]
  (try (bp/query-all-pruned browser :document candidate boundaries) nil
       (catch clojure.lang.ExceptionInfo e (select-keys (ex-data e) [:type :kind :value :message]))))

(def ^:private bad-selectors
  [["bad css candidate" {:q {:css "::bad(("}} [post] :css "::bad(("]
   ["bad css boundary" post [{:q {:css "::bad(("}}] :css "::bad(("]
   ["bad xpath candidate" {:q {:xpath "//a["}} [post] :xpath "//a["]
   ["bad xpath boundary" post [{:q {:xpath "//a["}}] :xpath "//a["]])

(deftest ^:e2e a-selector-the-browser-cannot-parse-is-one-error-in-both-modes
  (if-not h/live-playwright?
    (is true "skipped: SHIFTLEFTER_LIVE_PLAYWRIGHT unset")
    (with-page
      (fn [url]
        (with-playwright :found
          (fn [found]
            (with-playwright :current
              (fn [current]
                (bp/open-to! found url) (bp/open-to! current url)
                (doseq [[what candidate boundaries kind value] bad-selectors]
                  (testing what
                    (let [f (pruned-error found candidate boundaries)
                          s (pruned-error current candidate boundaries)]
                      (is (= {:type :browser/locator-invalid :kind kind :value value}
                             (dissoc s :message)))
                      (is (not (str/blank? (:message s))))
                      (is (= f s) "the same data, the browser's message included"))))
                (testing "a kind pruning cannot use is refused by name in both modes, before any call"
                  (doseq [b [found current]]
                    (is (= :browser/locator-unsupported
                           (:type (pruned-error b {:q "text=Like 1"} [post]))))))))))))))

(deftest ^:e2e the-webdriver-backend-gives-the-same-error
  (if-not (and h/live? h/live-playwright?)
    (is true "skipped: needs SHIFTLEFTER_LIVE_WEBDRIVER and SHIFTLEFTER_LIVE_PLAYWRIGHT")
    (with-page
      (fn [url]
        (let [c (:ok (eta-adapter/create-browser {:headless true}))]
          (try
            (with-playwright :current
              (fn [current]
                (bp/open-to! (:browser c) url) (bp/open-to! current url)
                (doseq [[what candidate boundaries kind value] bad-selectors]
                  (testing what
                    (let [w (pruned-error (:browser c) candidate boundaries)]
                      (is (= {:type :browser/locator-invalid :kind kind :value value} (dissoc w :message)))
                      (is (= w (pruned-error current candidate boundaries))
                          "both are Chrome: the message is the same too"))))))
            (finally (eta-adapter/close-browser c))))))))

(deftest ^:e2e the-number-of-members-is-fixed-when-the-hop-runs
  (if-not h/live-playwright?
    (is true "skipped: SHIFTLEFTER_LIVE_PLAYWRIGHT unset")
    (with-page
      (fn [url]
        (with-playwright :current
          (fn [browser]
            (bp/open-to! browser url)
            (let [members (own-posts browser)]
              (is (= posts (count members)))
              (testing "the list grows afterwards: the members already taken are still that many,
                        and each is whatever is at its position now"
                (.evaluate (pw-browser/page-of browser)
                           (str "() => document.querySelector(\"[data-testid='thread']\").insertAdjacentHTML('afterbegin', "
                                "\"<article data-testid='post' id='p0'><span data-testid='author'>Newcomer</span></article>\")"))
                (is (= posts (count members)))
                (is (= (into ["Newcomer"] (butlast all-authors)) (authors-of browser members)))
                (is (= (inc posts) (count (own-posts browser))) "a new hop sees the new length"))
              (testing "the scope goes before the next hop: an absent element after the budget, not a stale error"
                (let [last-member (peek members)]
                  (.evaluate (pw-browser/page-of browser) "() => { document.getElementById('p5').remove(); document.getElementById('p4').remove(); }")
                  (let [t0 (System/currentTimeMillis)
                        e (binding [bp/*op-timeout-ms* 500]
                            (try (bp/query-all-pruned browser last-member author [post]) nil
                                 (catch Exception e e)))
                        ms (- (System/currentTimeMillis) t0)]
                    (is (some? e))
                    (is (not (browser-errors/stale-member-error? e)))
                    (is (= :query-all-pruned (:op (ex-data e))))
                    (is (< 400 ms 3000) (str "waited the step's budget, took " ms " ms"))))))))))))

(deftest ^:e2e the-identity-read-works-on-a-current-member
  (if-not h/live-playwright?
    (is true "skipped: SHIFTLEFTER_LIVE_PLAYWRIGHT unset")
    (with-page
      (fn [url]
        (let [read (fn [browser declared]
                     (bp/open-to! browser url)
                     (let [button (first (bp/query-all-pruned browser (second (own-posts browser)) like [post]))]
                       (bp/computed-identity browser button declared)))]
          (with-playwright :current
            (fn [current]
              (is (= {:outcome :read :role "button" :name "Like 2"}
                     (read current {:role "button" :name "Like 2"}))
                  "confirmed by Playwright's own role engine")
              (let [drift (read current {:role "button" :name "Share"})]
                (is (= :read (:outcome drift)))
                (is (= "Like 2" (:name drift)) "a drifted name is read and named"))))
          (with-playwright :found
            (fn [found]
              (is (= :unverified (:outcome (read found {:role "button" :name "Like 2"})))
                  "a snapshot member cannot be asked: the difference this pins"))))))))
