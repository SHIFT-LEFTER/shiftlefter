(ns shiftlefter.webdriver.playwright.members-mode-test
  "sl-74hq (Warden 0.5.8), without a browser: a browser record whose
   `:members` mode is neither :current nor :found answers a nested lookup
   with an error that names the value — not Clojure's bare
   \"No matching clause\". Config loading refuses such a value at planning;
   this is the last line for a record built by hand."
  (:require [clojure.test :refer [deftest is testing]]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.webdriver.playwright.browser :as pwb]))

(defn- browser-in-mode [members]
  (pwb/make-playwright-browser
   (reify com.microsoft.playwright.Page (isClosed [_] false))
   {:playwright nil :browser nil :context nil
    :last-dialog (atom nil) :active-frame (atom nil) :members members}))

(deftest an-unknown-members-mode-is-named
  (doseq [[what call] [["a pruned hop" #(bp/query-all-pruned % {:el (reify com.microsoft.playwright.Locator)}
                                                             {:q {:css ".author"}} [{:q {:css ".quote"}}])]
                       ["a scoped XPath" #(bp/query-all % {:el (reify com.microsoft.playwright.Locator)}
                                                        {:q {:xpath "//span"}})]]]
    (testing what
      (let [e (try (call (browser-in-mode :fast)) nil (catch clojure.lang.ExceptionInfo e e))]
        (is (some? e))
        (is (re-find #"Unknown :members value :fast" (str (ex-message e))) (str (ex-message e)))))))
