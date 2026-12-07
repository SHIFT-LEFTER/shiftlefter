(ns shiftlefter.demo.fixture.playground.nesting
  "NESTING page (sl-73wa § 3): document → section → card → inner element,
   parent-anchored and self-rooted side by side, with the sl-w4eq addresses
   present in the DOM literally.

   Served at /playground/nesting. The glossary that addresses it ships at
   test/fixtures/playground/intents/ (test territory, never examples/).

   - `.um .account` — UserManagement.accounts (parent-anchored; the Account
     component has no :root). Each account owns `.login` rows, each login
     owns `.device` rows: UserManagement.accounts[-1].logins[-1].ip is the
     two-level address w4eq promises; …logins[-1].devices[-1].name is the
     three-level address NOBODY promises (incidental).
   - a `.banner` between accounts — the heterogeneous cell (§7.7) the
     precise :selector must skip.
   - `[data-testid='session']` — Sessions.active, SELF-ROOTED: the Session
     component carries :root, the collection has no :selector.
   - `.top-shelf .t-item` / `.bottom-shelf .b-item` — the same Tile component
     under two wrappers with identical inner markup (the example-06 case).
   - `.inbox .note` — Inbox.notifications, a collection whose COUNT is
     deliberately unpredictable: it cycles 2 → 3 → 5 per request. The
     LOCATORS.md anti-case (\"aim for a count you can state in advance\")."
  (:require [shiftlefter.demo.fixture.playground.common :as c]))

(defn- address-case [slug address support ref expect note]
  {:case (str "nesting." slug) :page :nesting :element "nesting.user-management"
   :strategy :address :support support :ref ref :address address :expect expect :note note})

(def cases
  (c/check-cases!
   [;; Quoted posts (sl-8c3l): the nearest-enclosing-instance rule with XPath on
    ;; BOTH sides — Post's :root is an absolute `//article[…]` XPath (the
    ;; boundary, and the `//` trap: evaluated inside an instance it matches the
    ;; whole document, so the script keeps only in-scope results — never the
    ;; scope itself), Post.author is a relative XPath element under that
    ;; boundary, Thread.heading an absolute `//h2` element of the
    ;; collection-owning intent at document scope (Conduit's Home.editArticle
    ;; shape). Same-type recursion: Post quotes Post.
    (assoc (address-case "posts.all" "Thread.posts[*]" :supported nil {:count 2}
                         "Two top-level posts; the quote inside the first is a Post too, pruned (it belongs to post 1).")
           :element "nesting.post-1")
    (assoc (address-case "posts.first.author" "Thread.posts[1].author" :supported nil {:text "alice"}
                         "The post's own author — never the quote's (bob), although both are `.//span[@class='author']`.")
           :element "nesting.post-1")
    (assoc (address-case "posts.first.quoted.author" "Thread.posts[1].quoted[1].author" :supported nil {:text "bob"}
                         "Descend into the quote explicitly and the quote's author is the answer.")
           :element "nesting.post-1.quote")
    (assoc (address-case "posts.second.quoted.none" "Thread.posts[2].quoted[*]" :supported nil {:count 0}
                         "Carol quotes nobody: an empty fan-out, not an error.")
           :element "nesting.post-2")
    (assoc (address-case "thread.heading" "Thread.heading" :supported nil {:text "Quoted posts"}
                         "An absolute `//h2[…]` XPath element on an intent that owns a collection — pruning applies, the heading is outside every boundary, so it resolves.")
           :element "nesting.quoted-posts-heading")
    (assoc (address-case "accounts.all" "UserManagement.accounts[*]" :supported nil {:count 3}
                         "Three accounts; the maintenance banner between them is not one (§7.7).")
           :element "nesting.account-1")
    (assoc (address-case "accounts.first.username" "UserManagement.accounts[1].username" :supported nil {:text "alice"}
                         "Post-index element on a parent-anchored collection.") :element "nesting.account-1")
    (assoc (address-case "accounts.last.username" "UserManagement.accounts[-1].username" :supported nil {:text "carol"}
                         "Negative index.") :element "nesting.account-3")
    (assoc (address-case "accounts.third.username" "UserManagement.accounts[3].username" :supported nil {:text "carol"}
                         "The sl-w4eq post-index address, literally.") :element "nesting.account-3")
    (assoc (address-case "sessions.all" "Sessions.active[*]" :supported nil {:count 3}
                         "Self-rooted: Session carries :root, the collection no :selector.") :element "nesting.session-1")
    (assoc (address-case "sessions.second.user" "Sessions.active[2].user" :supported nil {:text "bob"}
                         "Index into a self-rooted collection.") :element "nesting.session-2")
    (assoc (address-case "shelf.top.titles" "Shelf.top[*].title" :supported nil {:count 2}
                         "Same Tile under the first wrapper.") :element "nesting.tile-a")
    (assoc (address-case "shelf.bottom.first.title" "Shelf.bottom[1].title" :supported nil {:text "Tile C"}
                         "Same Tile under the second wrapper; identical inner markup, only the parent knows which.") :element "nesting.tile-c")
    (assoc (address-case "inbox.notifications" "Inbox.notifications[*]" :supported nil {:count-in #{2 3 5}}
                         "A count you cannot state in advance: cycles 2 → 3 → 5 per request. Resolves; defeats any fixed [n].") :element "nesting.inbox")
    ;; two levels: w4eq's contract — promised and asserted (sl-w4eq, 2026-10-22)
    (assoc (address-case "logins.last-of-last.ip" "UserManagement.accounts[-1].logins[-1].ip" :supported nil {:text "10.0.3.3"}
                         "Two-level nested indexing — the sl-w4eq address: promised, and asserted on both backends.") :element "nesting.account-3.login-3")
    (assoc (address-case "logins.first.all" "UserManagement.accounts[1].logins[*]" :supported nil {:count 2}
                         "Fan-out under an indexed instance.") :element "nesting.account-1.login-1")
    ;; A [*] address is a SET (sl-ww3a, sl-3hdd): every match of the rest of
    ;; the address in every instance, flattened. The accounts hold 2, 1 and 3
    ;; logins, so the instance count (3) is never the answer.
    (assoc (address-case "logins.all" "UserManagement.accounts[*].logins" :supported nil {:count 6}
                         "Every login of every account (2, 1 and 3): the set flattens across instances, never one per account.")
           :element "nesting.account-1.login-1")
    (assoc (address-case "logins.second.ips" "UserManagement.accounts[*].logins[2].ip" :supported nil {:count 2}
                         "Bob has one login, so his account contributes nothing; alice and carol each have a second.")
           :element "nesting.account-1.login-2")
    (assoc (address-case "logins.first.second.when" "UserManagement.accounts[1].logins[2].when" :supported nil {:text "2026-10-02"}
                         "Index under index, then an element.") :element "nesting.account-1.login-2")
    ;; three levels: nobody's contract
    (assoc (address-case "devices.deepest.name" "UserManagement.accounts[-1].logins[-1].devices[-1].name" :incidental nil {:text "tablet"}
                         "Three collection levels. Chair, 2026-10-22: \"If we accidentally support it, great… we don't care and we don't try and support anything higher.\" Unpromised, unblocked, unasserted.")
           :element "nesting.account-3.login-3.device-2")]))

;; -----------------------------------------------------------------------------
;; Markup
;; -----------------------------------------------------------------------------

(defn- device [slug name]
  (c/el "li" (merge {:class "device"} (c/tagged slug)) (c/el "span" {:class "name"} name)))

(defn- login [slug at ip devices]
  (c/el "li" (merge {:class "login"} (c/tagged slug))
        (c/el "span" {:class "when"} at) " " (c/el "span" {:class "ip"} ip)
        (when (seq devices) (c/el "ul" {:class "devices"} (apply str devices)))))

(defn- account [slug username logins]
  (c/el "div" (merge {:class "account"} (c/tagged slug))
        (c/el "span" {:class "username"} username)
        (c/el "ul" {:class "logins"} (apply str logins))))

(defn- session [slug user since]
  (c/el "div" (merge {:data-testid "session"} (c/tagged slug))
        (c/el "span" {:data-testid "user"} user) (c/el "span" {:data-testid "since"} since)))

(defn- tile [wrapper slug title]
  (c/el "div" {:class wrapper} (c/el "span" (merge {:class "title"} (c/tagged slug)) title)))

(defn- post
  "A post card (`article.post`); a quoted post nests inside as `article.post
   quote`. Both carry `span.author`, so only the nearest-enclosing-instance
   rule tells the post's author from the quote's."
  [slug author body quoted]
  (c/el "article" (merge {:class "post"} (c/tagged slug))
        (c/el "span" {:class "author"} author)
        (c/el "p" {:class "body"} body)
        (or quoted "")))

(defn- quote-post [slug author body]
  (c/el "article" (merge {:class "post quote"} (c/tagged slug))
        (c/el "span" {:class "author"} author)
        (c/el "p" {:class "body"} body)))

(def ^:private note-counts [2 3 5])

(defn next-note-count!
  "Advance the per-server cycle and return this request's notification count."
  [session-atom]
  (let [n (:playground/nesting-hits (swap! session-atom update :playground/nesting-hits (fnil inc -1)))]
    (nth note-counts (mod n (count note-counts)))))

(defn html [note-count]
  (c/page-shell
   {:title "Nesting"
    :cases cases
    :body (str
           "<p>Parent-anchored beside self-rooted; two collection levels promised and asserted (sl-w4eq), a third exhibited as incidental; a banner the account selector must skip; one collection whose count changes per request (this render: " note-count ").</p>\n"
           (c/el "section" (merge {:class "um"} (c/tagged "nesting.user-management"))
                 (c/el "h2" {} "User management")
                 (account "nesting.account-1" "alice"
                          [(login "nesting.account-1.login-1" "2026-10-01" "10.0.1.1" [(device "nesting.account-1.login-1.device-1" "laptop")])
                           (login "nesting.account-1.login-2" "2026-10-02" "10.0.1.2" [])])
                 (c/el "div" {:class "banner"} "Maintenance window Sunday 02:00")
                 (account "nesting.account-2" "bob"
                          [(login "nesting.account-2.login-1" "2026-10-03" "10.0.2.1" [])])
                 (account "nesting.account-3" "carol"
                          [(login "nesting.account-3.login-1" "2026-10-04" "10.0.3.1" [])
                           (login "nesting.account-3.login-2" "2026-10-05" "10.0.3.2" [(device "nesting.account-3.login-2.device-1" "desktop")])
                           (login "nesting.account-3.login-3" "2026-10-06" "10.0.3.3"
                                  [(device "nesting.account-3.login-3.device-1" "phone")
                                   (device "nesting.account-3.login-3.device-2" "tablet")])]))
           (c/el "section" {:class "sessions" :data-testid "sessions"}
                 (c/el "h2" {} "Active sessions")
                 (session "nesting.session-1" "alice" "09:00")
                 (session "nesting.session-2" "bob" "09:10")
                 (session "nesting.session-3" "carol" "09:20"))
           (c/el "section" {:class "shelves"}
                 (c/el "h2" {} "Shelves")
                 (c/el "div" {:class "top-shelf"} (tile "t-item" "nesting.tile-a" "Tile A") (tile "t-item" "nesting.tile-b" "Tile B"))
                 (c/el "div" {:class "bottom-shelf"} (tile "b-item" "nesting.tile-c" "Tile C") (tile "b-item" "nesting.tile-d" "Tile D") (tile "b-item" "nesting.tile-e" "Tile E")))
           (c/el "section" (merge {:class "inbox"} (c/tagged "nesting.inbox"))
                 (c/el "h2" {} "Inbox")
                 (apply str (for [i (range 1 (inc note-count))]
                              (c/el "div" {:class "note"} (c/el "span" {:class "text"} (str "Note " i))))))
           (c/el "section" (merge {:class "quoted-posts"} (c/tagged "nesting.quoted-posts"))
                 (c/el "h2" (c/tagged "nesting.quoted-posts-heading") "Quoted posts")
                 (c/el "p" {}
                       "What pruning does, in three sentences. A match belongs to its nearest enclosing instance: "
                       "when you ask for a post's author, any author inside a quoted post nested in it is excluded, "
                       "because the quote is an instance of a collection the Post intent declares. Pruning happens only at "
                       "declared collections — it is structure the author wrote down, not a guess — so an undeclared "
                       "lookalike inside the post still produces a loud ambiguous-element error. Elements and collection "
                       "selectors may use any locator kind; here the Post root and the author are both XPath.")
                 (post "nesting.post-1" "alice" "Dragons, a field guide."
                       (quote-post "nesting.post-1.quote" "bob" "Has anyone actually seen one?"))
                 (post "nesting.post-2" "carol" "Budget dragons: the thread." nil)))}))
