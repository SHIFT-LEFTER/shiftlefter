(ns shiftlefter.webdriver.pruned-member-ops-e2e-test
  "Live: every element operation of the browser protocol, performed on a
   member of a PRUNED collection (and on what is found beneath it), checked
   by its EFFECT on the page — the value typed, the option chosen, the
   event the page saw — with the step's per-op budget bound and unbound
   (sl-pbrc).

   The same body runs on WebDriver (Etaoin) and on Playwright in both
   `:members` modes. Under Playwright's :found mode such a
   member is an ElementHandle snapshot, not a Locator; sl-k22l's budget
   options broke ten of these operations on it and five more had never
   worked, and no test operated on one through the budget. The no-browser
   half of this guard is webdriver.playwright.receiver-ops-test.

   The page is served by a handler defined here (one HTML string): nothing
   is added to the bundled fixture for it.

   Gates: SHIFTLEFTER_LIVE_WEBDRIVER for Etaoin, SHIFTLEFTER_LIVE_PLAYWRIGHT=1
   for Playwright. Headless."
  (:require [clojure.test :refer [deftest is testing]]
            [shiftlefter.adapters.etaoin :as eta-adapter]
            [shiftlefter.adapters.playwright :as pw-adapter]
            [shiftlefter.browser.locators :as locators]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.demo.fixture.server :as srv]
            [shiftlefter.examples.e2e-helpers :as h]))

(def ^:private page-html
  "Two list items; the first holds a nested list of the same class, which
   is what makes the outer collection a pruned one (its own class is its
   boundary). Everything operated on lives in the SECOND outer item. Each
   event the page sees is written to an attribute of #log."
  (str
   "<!doctype html><html><head><title>Pruned member</title></head><body>"
   "<div id='log'>log</div>"
   "<ul>"
   "<li class='item'><a class='l' href='#'>one</a>"
   "<ul><li class='item'><a class='l' href='#'>inner</a></li></ul></li>"
   "<li class='item'>"
   "<a class='l' href='#' data-k='v'>two</a>"
   "<input class='i' value='w'>"
   "<input class='off' value='x' disabled>"
   "<select class='s'><option>a</option><option>b</option></select>"
   "<div class='src' draggable='true' style='width:80px;height:40px;background:#ccc'>drag</div>"
   "<div class='dst' style='width:120px;height:60px;background:#eee'>drop</div>"
   "<iframe class='f' srcdoc='&lt;p&gt;framed&lt;/p&gt;' style='width:100px;height:40px'></iframe>"
   "<div class='far' style='margin-top:3000px'>far</div>"
   "</li></ul>"
   "<script>"
   "const log = document.getElementById('log');"
   "const mark = k => log.setAttribute('data-' + k, '1');"
   "const second = document.querySelectorAll('body > ul > li.item')[1];"
   "const l = second.querySelector('.l');"
   "l.addEventListener('click', e => { e.preventDefault(); mark('click'); });"
   "l.addEventListener('dblclick', () => mark('dbl'));"
   "l.addEventListener('contextmenu', e => { e.preventDefault(); mark('ctx'); });"
   "l.addEventListener('mouseenter', () => mark('hover'));"
   "const src = second.querySelector('.src'), dst = second.querySelector('.dst');"
   "src.addEventListener('dragstart', e => e.dataTransfer.setData('text/plain', 'x'));"
   "dst.addEventListener('dragover', e => e.preventDefault());"
   "dst.addEventListener('drop', e => { e.preventDefault(); mark('drop'); });"
   "window.addEventListener('scroll', () => { if (window.scrollY > 500) mark('scrolled'); });"
   "</script></body></html>"))

(defn- handler [_request]
  {:status 200 :headers {"Content-Type" "text/html; charset=utf-8"} :body page-html})

(defn- q [m] (locators/resolve-locator m))

(defn- with-browser
  "Serve the page, open a headless `adapter` browser on it, call `(f browser url)`."
  [adapter members f]
  (let [{:keys [server port]} (srv/start-server handler)
        [create-fn close-fn] (case adapter
                               :etaoin [eta-adapter/create-browser eta-adapter/close-browser]
                               :playwright [pw-adapter/create-browser pw-adapter/close-browser])
        cap (:ok (create-fn (cond-> {:headless true} members (assoc :members members))))]
    (try
      (f (:browser cap) (str "http://127.0.0.1:" port "/"))
      (finally
        (close-fn cap)
        (srv/stop-server server)))))

(defn- member
  "The second member of the pruned `li.item` collection."
  [browser]
  (let [item (q {:css "li.item"})
        members (bp/query-all-pruned browser :document item [item])]
    (assert (= 2 (count members)) (str "expected 2 pruned members, got " (count members)))
    (second members)))

(defn- under
  "The first match of `css` beneath the pruned member."
  [browser css]
  (first (bp/query-all browser (member browser) (q {:css css}))))

(defn- logged?
  "Did the page see event `k`? Asked for up to two seconds: a scroll event
   is delivered after the scroll call returns."
  [browser k]
  (let [seen? #(= "1" (bp/get-attribute browser (q {:id "log"}) (str "data-" k)))
        deadline (+ (System/currentTimeMillis) 2000)]
    (loop []
      (cond (seen?) true
            (< deadline (System/currentTimeMillis)) false
            :else (do (Thread/sleep 50) (recur))))))

(def ^:private etaoin-frame-refusal
  "FOUND, not fixed here (sl-pbrc pin 5, parity): the WebDriver backend
   refuses to switch into a frame given as an element handle — a named
   refusal, not a crash. Playwright switches. The follow-up is sl-j4f1;
   when it lands this expectation becomes \"two\". Listed as a by-design
   difference in docs/INSTALL-TIERS.md § Errata (errata sl-j4f1 — the
   marker the errata guard test scans for)."
  "THREW switch-to-frame! does not support {:el} handle targets yet")

(def ^:private effects
  "[op (fn [browser]) expected per-adapter?] — the fn performs the op on the
   pruned member (or beneath it) and returns what the page then shows;
   `expected` is what that must equal, unless `per-adapter` names another
   answer for one backend (a recorded difference, never a silent one)."
  [[:click!        #(do (bp/click! % (under % ".l")) (logged? % "click")) true]
   [:doubleclick!  #(do (bp/doubleclick! % (under % ".l")) (logged? % "dbl")) true]
   [:rightclick!   #(do (bp/rightclick! % (under % ".l")) (logged? % "ctx")) true]
   [:move-to!      #(do (bp/move-to! % (under % ".l")) (logged? % "hover")) true]
   [:drag-to!      #(do (bp/drag-to! % (under % ".src") (under % ".dst")) (logged? % "drop")) true]
   [:fill!         #(do (bp/fill! % (under % ".i") "f") (bp/get-value % (under % ".i"))) "f"]
   [:type!         #(do (bp/type! % (under % ".i") "t") (bp/get-value % (under % ".i"))) "wt"]
   [:clear!        #(do (bp/clear! % (under % ".i")) (bp/get-value % (under % ".i"))) ""]
   [:select!       #(do (bp/select! % (under % ".s") "b") (bp/get-value % (under % ".s"))) "b"]
   [:scroll-to!    #(do (bp/scroll-to! % (under % ".far")) (logged? % "scrolled")) true]
   [:get-text      #(bp/get-text % (under % ".l")) "two"]
   [:get-attribute #(bp/get-attribute % (under % ".l") "data-k") "v"]
   [:get-value     #(bp/get-value % (under % ".i")) "w"]
   [:enabled?      #(vector (bp/enabled? % (under % ".i")) (bp/enabled? % (under % ".off"))) [true false]]
   [:visible?      #(bp/visible? % (under % ".l")) true]
   [:element-count #(vector (bp/element-count % (member %)) (bp/element-count % (under % ".l"))) [1 1]]
   [:switch-to-frame! #(do (bp/switch-to-frame! % (under % ".f"))
                           (bp/switch-to-main-frame! %)
                           (bp/get-text % (under % ".l"))) "two"
    {:etaoin etaoin-frame-refusal}]])

(defn run-matrix
  "Every operation × budget bound/unbound on a fresh load of the page.
   → [{:op :bound? :ok? :got}] — public so a one-off measurement can print
   the cells without the assertions."
  [adapter members]
  (with-browser adapter members
    (fn [browser url]
      (vec (for [[op f expected per-adapter] effects
                 :let [expected (get per-adapter adapter expected)]
                 bound? [false true]]
             (do (bp/open-to! browser url)
                 (let [got (try (if bound?
                                  (binding [bp/*op-timeout-ms* 3000] (f browser))
                                  (f browser))
                                (catch Throwable t
                                  (str "THREW " (or (ex-message t) t))))]
                   {:op op :bound? bound? :ok? (= expected got) :got got})))))))

(defn- matrix-is-green [adapter members]
  (testing (str adapter (when members (str " " members)))
    (doseq [{:keys [op bound? ok? got]} (run-matrix adapter members)]
      (is ok? (str op (if bound? ", budget bound" ", no budget") " → " (pr-str got))))))

(deftest ^:e2e pruned-member-operations-playwright
  (if h/live-playwright?
    (doseq [members [:found :current]] (matrix-is-green :playwright members))
    (is true "skipped: SHIFTLEFTER_LIVE_PLAYWRIGHT unset")))

(deftest ^:e2e pruned-member-operations-etaoin
  (if h/live?
    (matrix-is-green :etaoin nil)
    (is true "skipped: SHIFTLEFTER_LIVE_WEBDRIVER unset")))
