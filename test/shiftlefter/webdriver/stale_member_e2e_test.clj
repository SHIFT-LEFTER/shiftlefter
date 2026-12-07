(ns shiftlefter.webdriver.stale-member-e2e-test
  "Live, both backends (sl-g42r): the staleness table of the sl-tubq report
   (notes/playwright-handles-vs-locators-2026-11-16.md), every cell with the
   answer it must give now.

   The member is `Thread.post[2].author` (\"Author 2\"). The page changes
   BETWEEN finding the member and using it:

   - removed:     post 2 is deleted (post 3 is then the second post)
   - re-rendered: the list is rebuilt with the same content — new nodes
   - shifted:     a post is added on top; the found node is still there

   This first table is the WebDriver backend and Playwright under
   `:members :found` (a member is the node that was found). `:found` is NOT
   Playwright's default, so every Playwright browser here names it.

   Bare adapter call: a removed or re-rendered member is the stale-member
   error for a read, for `visible?`, for a count and for a click (and the
   click is never delivered); a shifted one is still the node that was found.

   Whole step: a verify step looks again and answers from the page as it
   is; an action finds the member again and acts ONCE more, by position,
   and the step carries the mark. Same answers on both backends.

   The same table is pinned for Playwright's default, `:members :current`
   (sl-x7rw), where a member is whatever is at that address now, looked up
   again at each use: nothing is ever stale, no step is retried, and the
   answer is whatever is at that position when the step looks — always a real
   member, never a nested one.

   Gates: SHIFTLEFTER_LIVE_PLAYWRIGHT=1 and SHIFTLEFTER_LIVE_WEBDRIVER=1.
   Headless. The page is served by a handler in this file."
  (:require [shiftlefter.webdriver.playwright.browser :as pw-browser]
            [babashka.fs :as fs]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [etaoin.api :as eta]
            [shiftlefter.adapters.etaoin :as eta-adapter]
            [shiftlefter.adapters.playwright :as pw-adapter]
            [shiftlefter.browser.errors :as browser-errors]
            [shiftlefter.browser.intent :as bi]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.capabilities.ctx :as cap]
            [shiftlefter.demo.fixture.server :as srv]
            [shiftlefter.examples.e2e-helpers :as h]
            [shiftlefter.intent.loader :as loader]
            [shiftlefter.intent.state :as intent-state]
            [shiftlefter.step :as step]
            [shiftlefter.stepdefs.browser]
            [shiftlefter.stepengine.bind :as bind]
            [shiftlefter.stepengine.bindings :as bindings]
            [shiftlefter.stepengine.registry :as registry]))

;; -----------------------------------------------------------------------------
;; The page and its glossary (the report's: posts that nest a quoted post)
;; -----------------------------------------------------------------------------

(def ^:private posts 10)

(def ^:private page-html
  (str
   "<!doctype html><html><head><title>Thread</title></head><body>"
   "<div data-testid='thread'>"
   (str/join
    (for [i (range 1 (inc posts))]
      (str "<article data-testid='post' id='p" i "'>"
           "<span data-testid='author'>Author " i "</span>"
           "<article data-testid='post'><span data-testid='author'>Quoted " i "</span></article>"
           "</article>")))
   "</div>"
   "<script>document.addEventListener('click', e => {"
   " if (e.target.matches(\"[data-testid='author']\")) document.body.dataset.clicked = e.target.textContent; });"
   "</script></body></html>"))

(def ^:private glossary
  {"thread.edn" {:intent "Thread" :elements {}
                 :root {:web {:css "[data-testid='thread']"}}
                 :collections {:post {:intent "Post" :cardinality :many}}}
   "post.edn"   {:intent "Post"
                 :root {:web {:css "article[data-testid='post']"}}
                 :elements {:author {:bindings {:web {:css "[data-testid='author']"}}}}
                 :collections {:quoted {:intent "Post" :optional true :count {:max 1}}}}})

(def ^:private changes
  {:removed    "document.getElementById('p2').remove()"
   :removed-last (str "document.getElementById('p" posts "').remove()")
   :re-rendered "(() => { const t = document.querySelector(\"[data-testid='thread']\"); t.innerHTML = t.innerHTML; })()"
   :shifted    (str "document.querySelector(\"[data-testid='thread']\").insertAdjacentHTML('afterbegin', "
                    "\"<article data-testid='post' id='p0'><span data-testid='author'>Newcomer</span></article>\")")})

(def ^:private member "Thread.post[2].author")

;; -----------------------------------------------------------------------------
;; A browser per backend, and one that changes the page at the chosen moment
;; -----------------------------------------------------------------------------

(defn- open-backend
  "→ {:browser :js! (fn [script]) :close!}, headless. `:playwright` is the
   snapshot mode, named outright (`:members :found`) because it is not the
   default; `:playwright-current` is `:members :current`, named outright
   too."
  [adapter]
  (case adapter
    (:playwright :playwright-current)
    (let [c (:ok (pw-adapter/create-browser
                  {:headless true :members (if (= :playwright-current adapter) :current :found)}))
                      b (:browser c)]
                  {:browser b
                   :js! (fn [script] (.evaluate (pw-browser/page-of b) script))
                   :close! #(pw-adapter/close-browser c)})
    :etaoin (let [c (:ok (eta-adapter/create-browser {:headless true}))
                  b (:browser c)]
              {:browser b
               :js! (fn [script] (eta/js-execute (:driver b) (str "return " script ";")))
               :close! #(eta-adapter/close-browser c)})))

(def ^:private make-delegate
  "(fn [dispatch]) → an IBrowser whose every method calls
   `(dispatch :method-name arg…)`; generated from the protocol's own method
   list, so it cannot fall behind it."
  (eval
   (list 'fn ['dispatch]
         (concat
          (list 'reify 'shiftlefter.browser.protocol/IBrowser)
          (for [[k {:keys [name arglists]}] (:sigs bp/IBrowser)
                args arglists
                :let [params (mapv #(symbol (str "a" %)) (range (dec (count args))))]]
            (list name (into ['_] params) (concat (list 'dispatch k) params)))))))

(defn- once-before
  "An IBrowser over `browser` that runs `(change!)` once, immediately
   before the first call of `method` — the moment between finding a member
   and using it."
  [browser method change!]
  (let [done? (atom false)]
    (make-delegate
     (fn [k & args]
       (when (and (= k method) (compare-and-set! done? false true)) (change!))
       (apply (ns-resolve 'shiftlefter.browser.protocol (symbol (name k))) browser args)))))

(defn- with-backend
  "Serve the page, open `adapter`, load the glossary and the builtin steps;
   call `(f {:browser :js! :fresh! :intents})`."
  [adapter f]
  (let [{:keys [server port]} (srv/start-server
                               (fn [_] {:status 200
                                        :headers {"Content-Type" "text/html; charset=utf-8"}
                                        :body page-html}))
        dir (str (fs/create-temp-dir {:prefix "sl-stale-member"}))
        {:keys [browser js! close!]} (open-backend adapter)]
    (try
      (doseq [[file content] glossary] (spit (str (fs/file dir file)) (pr-str content)))
      (registry/clear-registry!)
      (require 'shiftlefter.stepdefs.browser :reload)
      (intent-state/reload-intents! dir)
      (f {:browser browser
          :js! js!
          :fresh! #(bp/open-to! browser (str "http://127.0.0.1:" port "/"))
          :intents (:ok (loader/load-all-intents dir))})
      (finally
        (close!)
        (intent-state/clear-intents!)
        (srv/stop-server server)
        (fs/delete-tree dir)))))

(defn- clicked [js!] (js! "document.body.dataset.clicked || null"))

;; -----------------------------------------------------------------------------
;; The bare adapter call
;; -----------------------------------------------------------------------------

(def ^:private uses
  "[label (fn [browser target js!]) → what a LIVE member answers]"
  [["read text" (fn [b t _] (bp/get-text b t)) "Author 2"]
   ["visible?" (fn [b t _] (bp/visible? b t)) true]
   ["count" (fn [b t _] (bp/element-count b t)) 1]
   ["click" (fn [b t js!] (bp/click! b t) (clicked js!)) "Author 2"]])

(defn- bare-calls [adapter]
  (with-backend adapter
    (fn [{:keys [browser js! fresh! intents]}]
      (doseq [[change stale?] [[:removed true] [:re-rendered true] [:shifted false]]
              [label use live-answer] uses]
        (testing (str adapter ", " (name change) ", " label)
          (fresh!)
          (let [target (bi/resolve-target browser intents member :web)
                _ (js! (changes change))
                got (binding [bp/*op-timeout-ms* 1500]
                      (try (use browser target js!) (catch Exception e e)))]
            (if stale?
              (do (is (instance? Exception got) (str "answered " (pr-str got) " from a node that is gone"))
                  (is (browser-errors/stale-member-error? got) (str (some-> got ex-message)))
                  (when (= "click" label)
                    (is (nil? (clicked js!)) "the click was never delivered")))
              (is (= live-answer got) "the found node is still in the page: still that node"))))))))

(deftest ^:e2e a-stale-member-is-the-named-error-playwright
  (if h/live-playwright?
    (bare-calls :playwright)
    (is true "skipped: SHIFTLEFTER_LIVE_PLAYWRIGHT unset")))

(deftest ^:e2e a-stale-member-is-the-named-error-etaoin
  (if h/live?
    (bare-calls :etaoin)
    (is true "skipped: SHIFTLEFTER_LIVE_WEBDRIVER unset")))

;; --- `:members :current`: looked up again at each use, never stale (sl-x7rw) ---

(def ^:private current-answers
  "change → what [read text, visible?, count, click] answer. The member is
   the second of the thread's own posts at the moment of use."
  {:removed     ["Author 3" true 1 "Author 3"]
   :re-rendered ["Author 2" true 1 "Author 2"]
   :shifted     ["Author 1" true 1 "Author 1"]})

(deftest ^:e2e a-current-member-is-looked-up-again-and-is-never-stale-playwright
  (if h/live-playwright?
    (with-backend :playwright-current
      (fn [{:keys [browser js! fresh! intents]}]
        (doseq [[change answers] current-answers
                [[label use _] expected] (map vector uses answers)]
          (testing (str ":current, " (name change) ", " label)
            (fresh!)
            (let [target (bi/resolve-target browser intents member :web)
                  _ (js! (changes change))
                  got (binding [bp/*op-timeout-ms* 1500]
                        (try (use browser target js!) (catch Exception e e)))]
              (is (= expected got)))))
        (testing ":current, the list shrank below the member's position: absent, after waiting its budget"
          (fresh!)
          (let [target (bi/resolve-target browser intents (str "Thread.post[" posts "].author") :web)]
            (js! (changes :removed-last))
            (is (false? (bp/visible? browser target)))
            (is (= 0 (bp/element-count browser target)))
            (let [e (binding [bp/*op-timeout-ms* 500]
                      (try (bp/get-text browser target) (catch Exception e e)))]
              (is (instance? Exception e))
              (is (not (browser-errors/stale-member-error? e)) "absent, not stale")
              (is (re-find #"sl-prune=" (str (ex-message e)))
                  "the failure names the pruned collection and the position"))))))
    (is true "skipped: SHIFTLEFTER_LIVE_PLAYWRIGHT unset")))

;; -----------------------------------------------------------------------------
;; The whole step
;; -----------------------------------------------------------------------------

(defn- run-step!
  "Run builtin step `text` on `browser` under a 1500 ms deadline.
   → {:outcome :passed | :failed-after-retrying | :failed-at-once
      :type <error type> :retried [refs]}"
  [browser text]
  (let [ctx (cap/assoc-capability {} :web browser :ephemeral :alice)
        stepdef (or (first (filter #(re-matches (:pattern %) text) (registry/all-stepdefs)))
                    (throw (ex-info (str "no stepdef for " text) {})))
        matcher (doto (re-matcher (:pattern stepdef) text) (.matches))
        raw (mapv #(.group matcher %) (range 1 (inc (.groupCount matcher))))
        kinds (bind/default-slot-kinds (:metadata stepdef) (count raw))
        captures (:ok (bindings/normalize-captures raw kinds ctx))
        args (if (= (:arity stepdef) (inc (count captures))) (into [ctx] captures) captures)
        retried (atom [])
        thrown (binding [step/*identity-outcomes* (atom [])
                         step/*stale-retries* retried
                         shiftlefter.stepdefs.browser/*retry-timeout-ms* 1500
                         shiftlefter.stepdefs.browser/*wait-timeout-ms* 1500]
                 (try (apply (:fn stepdef) args) nil
                      (catch Exception e e)))
        d (ex-data thrown)]
    {:outcome (cond (nil? thrown) :passed
                    (= :step/poll-timeout (:type d)) :failed-after-retrying
                    :else :failed-at-once)
     :type (:type d)
     :message (some-> thrown ex-message)
     :retried @retried}))

(def ^:private step-cases
  "[change step-text the-method-the-change-precedes expected]
   expected: {:outcome … :clicked <what the page saw clicked> :retried? bool}"
  [[:removed (str ":alice should see " member " with text 'Author 2'") :get-text
    {:outcome :failed-after-retrying}]                 ; was, on Playwright: PASSED on the removed node's old text
   [:removed (str ":alice clicks " member) :click!
    {:outcome :passed :clicked "Author 3" :retried? true}] ; found again BY POSITION: what is second now (ruling 3)
   [:removed-last (str ":alice clicks Thread.post[" posts "].author") :click!
    {:outcome :failed-at-once :clicked nil :retried? true}] ; the second find has no such index
   [:re-rendered (str ":alice should see " member " with text 'Author 2'") :get-text
    {:outcome :passed}]
   [:re-rendered (str ":alice clicks " member) :click!
    {:outcome :passed :clicked "Author 2" :retried? true}] ; was a false failure on both backends
   [:re-rendered (str ":alice should not see " member) :visible?
    {:outcome :failed-at-once :type :browser/assertion-failed}] ; was: could pass on the dead node
   [:shifted (str ":alice should see " member " with text 'Author 2'") :get-text
    {:outcome :passed}]
   [:shifted (str ":alice clicks " member) :click!
    {:outcome :passed :clicked "Author 2" :retried? false}]])

(def ^:private current-step-cases
  "The same moments under `:members :current`: the member is the second of the
   thread's own posts AT THE MOMENT THE STEP LOOKS. No stale error, no retry
   mark, in any row."
  [[:removed (str ":alice should see " member " with text 'Author 2'") :get-text
    {:outcome :failed-after-retrying}]                 ; Author 2 is gone; the second post is Author 3
   [:removed (str ":alice should see " member " with text 'Author 3'") :get-text
    {:outcome :passed}]
   [:removed (str ":alice clicks " member) :click!
    {:outcome :passed :clicked "Author 3" :retried? false}]
   [:removed-last (str ":alice clicks Thread.post[" posts "].author") :click!
    {:outcome :failed-at-once :clicked nil :retried? false}] ; no tenth member any more: waits its budget, absent
   [:re-rendered (str ":alice should see " member " with text 'Author 2'") :get-text
    {:outcome :passed}]
   [:re-rendered (str ":alice clicks " member) :click!
    {:outcome :passed :clicked "Author 2" :retried? false}]
   [:re-rendered (str ":alice should not see " member) :visible?
    {:outcome :failed-at-once :type :browser/assertion-failed}]
   [:shifted (str ":alice should see " member " with text 'Author 2'") :get-text
    {:outcome :failed-after-retrying}]                 ; the second post is now Author 1 (the snapshot mode passes here)
   [:shifted (str ":alice should see " member " with text 'Author 1'") :get-text
    {:outcome :passed}]                                ; a real member: never the post quoted inside the newcomer's neighbour
   [:shifted (str ":alice clicks " member) :click!
    {:outcome :passed :clicked "Author 1" :retried? false}]])

(defn- whole-steps [adapter cases]
  (with-backend adapter
    (fn [{:keys [browser js! fresh!]}]
      (doseq [[change text method expected] cases]
        (testing (str adapter ", " (name change) ": " text)
          (fresh!)
          (let [b (once-before browser method #(js! (changes change)))
                {:keys [outcome type message retried]} (run-step! b text)]
            (is (= (:outcome expected) outcome) (str type " — " message))
            (when (:type expected)
              (is (= (:type expected) type)))
            (when (contains? expected :clicked)
              (is (= (:clicked expected) (clicked js!)) "what the page saw clicked"))
            (when (contains? expected :retried?)
              (is (= (:retried? expected) (boolean (seq retried)))
                  "the step carries the stale-retry mark exactly when it found the member twice"))))))))

(deftest ^:e2e the-step-layer-answers-from-the-page-as-it-is-playwright
  (if h/live-playwright?
    (whole-steps :playwright step-cases)
    (is true "skipped: SHIFTLEFTER_LIVE_PLAYWRIGHT unset")))

(deftest ^:e2e the-step-layer-answers-from-the-page-as-it-is-etaoin
  (if h/live?
    (whole-steps :etaoin step-cases)
    (is true "skipped: SHIFTLEFTER_LIVE_WEBDRIVER unset")))

(deftest ^:e2e the-step-layer-answers-by-address-under-current-playwright
  (if h/live-playwright?
    (whole-steps :playwright-current current-step-cases)
    (is true "skipped: SHIFTLEFTER_LIVE_PLAYWRIGHT unset")))
