(ns shiftlefter.demo.fixture.access
  "Access page set (sl-93gh): a small three-role app on the bundled fixture
   server, built so the derived-denials rulings of the stage 2 sitting
   (notes/derived-denials-stage2-sitting-2026-11-13.md) have something to run
   against that Conduit cannot show. Test-surface material, like the locator
   playground: nothing here is demo- or example-facing.

   Register with `:access`. Three user types: guest (no session), user,
   admin. The role is `:role` on a structured `:users` entry
   (`{\"ada\" {:password \"secret\" :role :admin}}`); a logged-in user with
   no role is a `:user`.

   | Route | Let in | Everyone else gets |
   |---|---|---|
   | GET /access            | everyone    | |
   | GET /access/login      | everyone    | (POST logs in, lands on /access) |
   | GET /access/logout     | everyone    | (ends the session, lands on login) |
   | GET /access/members    | user, admin | guest: 302 to login |
   | GET /access/admin      | admin       | guest: 302 to login; user: 302 to /access/forbidden |
   | GET /access/forbidden  | everyone    | the separate forbidden page |
   | GET /access/reports    | admin       | guest, user: 200 IN PLACE — same address, the nav, the page's own heading, and `#access-error` beside it |
   | GET /access/preview    | user, admin | guest: 200 with the content, then the page moves itself to login after `:flash-ms` |
   | GET /access/late       | user, admin | guest: 302 to login. Content after `:late-ms`; admin's `#late-export` after `:late-control-ms` |
   | GET /access/retired    | nobody      | guest: 302 to login; user, admin: 302 to forbidden |
   | GET /access/confirm    | user, admin WITH a draft | no draft: 302 to members; guest: 302 to login |
   | POST /access/draft     | user, admin | sets the draft, 302 to confirm; guest: 302 to login |
   | GET /access/restless   | everyone    | flips between its content and `#access-error` every `:restless-ms`; never settles |
   | GET /access/stuck      | everyone    | a spinner; the content never arrives |
   | GET /access/enter/:token | a seeded token | 404 — and 404 for everyone on a server started without tokens |

   Controls: the nav (on every page) shows Members and Logout to user and
   admin, Admin to admin, Login to guest. Members shows `#members-audit` to
   admin only, `#members-invite` to both — DISABLED for user (the native
   `disabled` attribute, ruling S16) — and `#members-archive` to both with
   `aria-disabled=\"true\"` and no native disabled state: the control the two
   browser backends read differently by design (WebDriver enabled — the
   native HTML state; Playwright disabled — it counts aria-disabled; the
   errata is sl-d5c4), kept so a live test pins the difference.

   ## Behaviors — all under `:behaviors {:access {…}}`

   - `:flash-ms` (250), `:late-ms` (1000), `:late-control-ms` (3000),
     `:restless-ms` (400) — the page timings, in ms from page load.
   - `:tokens` `{\"token\" \"username\"}` — off by default. When given,
     GET /access/enter/:token signs the browser in (a cookie that outlives the
     browser, value = the token) and a `fixture-session` cookie carrying a
     seeded token IS a login. This is the door for a login that is not the
     form: a function login, a saved browser profile.
   - `:refusal-ends-session?` (false) — a logged-in user who is refused is
     logged out by the refusal (sitting ruling S21).

   The SL project that declares these pages is the shipped example
   examples/09-derived-denials/sl/ (sl-owyb); its README has a one-line
   edit for every answer the matrix can give."
  (:require [clojure.string :as str]
            [shiftlefter.demo.fixture.handler :as handler]
            [shiftlefter.demo.fixture.pages :as pages]))

;; -----------------------------------------------------------------------------
;; Config, identity
;; -----------------------------------------------------------------------------

(def defaults
  "The page timings (ms from page load) when `:behaviors :access` is silent."
  {:flash-ms 250 :late-ms 1000 :late-control-ms 3000 :restless-ms 400})

(defn- opts [behaviors] (merge defaults (:access behaviors)))

(defn- username
  "Who the request is: the session's user, else the user a seeded token in
   the session cookie names (only when the server was started with tokens)."
  [request behaviors]
  (or (handler/current-user request)
      (get (:tokens (opts behaviors)) (:session-id request))))

(defn- role
  "`:guest`, `:user` or `:admin` for the request."
  [request users behaviors]
  (if-let [u (username request behaviors)]
    (let [entry (get users u)]
      (or (when (map? entry) (:role entry)) :user))
    :guest))

;; The cookie name is handler.clj's (private there); this page set writes two
;; cookies handler.clj has no helper for — one that outlives the browser, and
;; a clearing one on an arbitrary response.
(def ^:private cookie-name "fixture-session")

(defn- with-cookie [response value attrs]
  (update response :headers assoc
          "Set-Cookie" (str cookie-name "=" value "; Path=/; HttpOnly" attrs)))

;; -----------------------------------------------------------------------------
;; HTML
;; -----------------------------------------------------------------------------

(defn- link [id href text] (str "<a id=\"" id "\" href=\"" href "\">" text "</a> "))

(defn- nav [role]
  (str "<nav id=\"access-nav\">"
       (link "nav-home" "/access" "Home")
       (when (#{:user :admin} role) (link "nav-members" "/access/members" "Members"))
       (when (= :admin role) (link "nav-admin" "/access/admin" "Admin"))
       (if (= :guest role)
         (link "nav-login" "/access/login" "Log in")
         (link "nav-logout" "/access/logout" "Log out"))
       "</nav>"))

(defn- page
  "The shell every page shares: the nav for `role`, then `body`."
  [role title body]
  (str "<!DOCTYPE html>\n<html><head><meta charset=\"utf-8\"><title>" title
       "</title></head><body>" (nav role) "<main>" body "</main></body></html>"))

(defn- ok [role title body] (handler/html-response 200 (page role title body)))

(def ^:private access-error
  "<p id=\"access-error\" role=\"alert\">You do not have access to this page.</p>")

(defn- script [js] (str "<script>" js "</script>"))

;; -----------------------------------------------------------------------------
;; Refusing
;; -----------------------------------------------------------------------------

(defn- refuse
  "Return `response` as a refusal. With `:refusal-ends-session?` on, a
   logged-in user is logged out by it (S21): the session is dropped and the
   cookie cleared."
  [request session-atom behaviors response]
  (if (and (:refusal-ends-session? (opts behaviors)) (username request behaviors))
    (do (handler/logout! session-atom (:session-id request))
        (with-cookie response "" "; Max-Age=0"))
    response))

(defn- to-login [request session-atom behaviors]
  (refuse request session-atom behaviors (handler/redirect "/access/login")))

(defn- to-forbidden [request session-atom behaviors]
  (refuse request session-atom behaviors (handler/redirect "/access/forbidden")))

;; -----------------------------------------------------------------------------
;; Handlers
;; -----------------------------------------------------------------------------

(defn- get-home [request _session-atom users behaviors & _ctx]
  (ok (role request users behaviors) "Home"
      "<h1 id=\"home-heading\">Access fixture</h1><p>A public page.</p>"))

(defn- login-html [role error]
  (page role "Log in"
        (str "<h1 id=\"login-heading\">Log in</h1>"
             (when error (str "<p id=\"login-error\">" error "</p>"))
             "<form method=\"POST\" action=\"/access/login\">"
             "<label for=\"username\">Username</label><input type=\"text\" id=\"username\" name=\"username\">"
             "<label for=\"password\">Password</label><input type=\"password\" id=\"password\" name=\"password\">"
             "<button type=\"submit\" id=\"login-submit\">Log in</button></form>")))

(defn- get-login [request _session-atom users behaviors & _ctx]
  (handler/html-response 200 (login-html (role request users behaviors) nil)))

(defn- form-params [request]
  (let [body (:body request)
        text (cond (string? body) body (nil? body) "" :else (slurp body))]
    (into {} (for [pair (str/split text #"&")
                   :let [[k v] (str/split pair #"=" 2)]
                   :when (and (seq k) v)]
               [(keyword k) (java.net.URLDecoder/decode v "UTF-8")]))))

(defn- post-login [request session-atom users _behaviors & _ctx]
  (let [{:keys [username password]} (form-params request)
        sid (:session-id request)]
    (if (handler/authenticate! session-atom sid users username password)
      (handler/redirect-with-session "/access" sid)
      (handler/html-response 200 (login-html :guest "Invalid username or password")))))

(defn- get-logout [request session-atom _users _behaviors & _ctx]
  (handler/logout! session-atom (:session-id request))
  (with-cookie (handler/redirect "/access/login") "" "; Max-Age=0"))

(defn- get-enter [request _session-atom _users behaviors & _ctx]
  (let [token (get-in request [:path-params :token])]
    (if (contains? (:tokens (opts behaviors)) token)
      (with-cookie (handler/redirect "/access/members") token "; Max-Age=86400")
      (handler/html-response 404 "<html><body><h1>404 Not Found</h1></body></html>"))))

(defn- get-members [request session-atom users behaviors & _ctx]
  (let [r (role request users behaviors)]
    (if (= :guest r)
      (to-login request session-atom behaviors)
      (ok r "Members"
          (str "<h1>Members</h1>"
               "<p id=\"members-welcome\">Welcome, " (username request behaviors) ".</p>"
               (when (= :admin r) (link "members-audit" "/access/admin" "Audit log"))
               "<button type=\"button\" id=\"members-invite\"" (when (= :user r) " disabled") ">Invite a member</button>"
               "<button type=\"button\" id=\"members-archive\" aria-disabled=\"true\">Archive</button>"
               "<form method=\"POST\" action=\"/access/draft\">"
               "<button type=\"submit\" id=\"members-start-draft\">Start a draft</button></form>")))))

(defn- get-admin [request session-atom users behaviors & _ctx]
  (case (role request users behaviors)
    :guest (to-login request session-atom behaviors)
    :user (to-forbidden request session-atom behaviors)
    (ok :admin "Admin" "<h1>Admin</h1><p id=\"admin-panel\">Every setting.</p>")))

(defn- get-forbidden [request _session-atom users behaviors & _ctx]
  (ok (role request users behaviors) "Forbidden"
      "<h1 id=\"forbidden-heading\">Forbidden</h1><p>This page is not for you.</p>"))

(defn- get-reports
  "The refusal IN PLACE, and the hard case of it: the refused page keeps its
   address, its nav AND its own heading; only the table is replaced by the
   access error."
  [request session-atom users behaviors & _ctx]
  (let [r (role request users behaviors)
        heading "<h1 id=\"reports-heading\">Reports</h1>"]
    (if (= :admin r)
      (ok r "Reports" (str heading "<table id=\"reports-table\"><tr><td>Q3</td><td>41</td></tr></table>"))
      (refuse request session-atom behaviors
              (ok r "Reports" (str heading access-error))))))

(defn- get-preview
  "Flashes, then moves: a guest is SERVED the content, and the page's own
   script sends the browser to login after `:flash-ms`."
  [request _session-atom users behaviors & _ctx]
  (let [r (role request users behaviors)
        content "<h1>Preview</h1><p id=\"preview-content\">The preview.</p>"]
    (ok r "Preview"
        (str content
             (when (= :guest r)
               (script (str "setTimeout(function(){location.replace('/access/login');},"
                            (:flash-ms (opts behaviors)) ");")))))))

(defn- reveal-js [id ms]
  (str "setTimeout(function(){document.getElementById('" id "').hidden=false;}," ms ");"))

(defn- get-late [request session-atom users behaviors & _ctx]
  (let [r (role request users behaviors)
        {:keys [late-ms late-control-ms]} (opts behaviors)]
    (if (= :guest r)
      (to-login request session-atom behaviors)
      (ok r "Late"
          (str "<h1>Late</h1><p id=\"late-spinner\">Loading…</p>"
               "<p id=\"late-content\" hidden>The content, late.</p>"
               (when (= :admin r) "<button type=\"button\" id=\"late-export\" hidden>Export</button>")
               (script (str (reveal-js "late-content" late-ms)
                            (when (= :admin r) (reveal-js "late-export" late-control-ms)))))))))

(defn- get-retired [request session-atom users behaviors & _ctx]
  (if (= :guest (role request users behaviors))
    (to-login request session-atom behaviors)
    (to-forbidden request session-atom behaviors)))

(defn- draft? [request] (boolean (:draft (:session request))))

(defn- get-confirm [request session-atom users behaviors & _ctx]
  (let [r (role request users behaviors)]
    (cond
      (= :guest r) (to-login request session-atom behaviors)
      (draft? request) (ok r "Confirm" "<h1>Confirm</h1><p id=\"confirm-summary\">Your draft is ready to send.</p>")
      :else (handler/redirect "/access/members"))))

(defn- post-draft [request session-atom users behaviors & _ctx]
  (if (= :guest (role request users behaviors))
    (to-login request session-atom behaviors)
    (do (swap! session-atom assoc-in [(:session-id request) :draft] true)
        (handler/redirect "/access/confirm"))))

(defn- get-restless
  "Never settles: the content and the access error take turns, one
   `:restless-ms` each."
  [request _session-atom users behaviors & _ctx]
  (ok (role request users behaviors) "Restless"
      (str "<h1>Restless</h1><p id=\"restless-content\">The content.</p>"
           "<p id=\"access-error\" role=\"alert\" hidden>You do not have access to this page.</p>"
           (script (str "setInterval(function(){"
                        "var c=document.getElementById('restless-content'),e=document.getElementById('access-error');"
                        "c.hidden=!c.hidden;e.hidden=!e.hidden;}," (:restless-ms (opts behaviors)) ");")))))

(defn- get-stuck [request _session-atom users behaviors & _ctx]
  (ok (role request users behaviors) "Stuck"
      "<h1>Stuck</h1><p id=\"stuck-spinner\">Loading…</p>"))

;; -----------------------------------------------------------------------------
;; Registration
;; -----------------------------------------------------------------------------

(pages/defpage :access
  {:routes [["GET" "/access" :get-home]
            ["GET" "/access/login" :get-login]
            ["POST" "/access/login" :post-login]
            ["GET" "/access/logout" :get-logout]
            ["GET" "/access/enter/:token" :get-enter]
            ["GET" "/access/members" :get-members]
            ["GET" "/access/admin" :get-admin]
            ["GET" "/access/forbidden" :get-forbidden]
            ["GET" "/access/reports" :get-reports]
            ["GET" "/access/preview" :get-preview]
            ["GET" "/access/late" :get-late]
            ["GET" "/access/retired" :get-retired]
            ["GET" "/access/confirm" :get-confirm]
            ["POST" "/access/draft" :post-draft]
            ["GET" "/access/restless" :get-restless]
            ["GET" "/access/stuck" :get-stuck]]
   :handlers {:get-home get-home
              :get-login get-login
              :post-login post-login
              :get-logout get-logout
              :get-enter get-enter
              :get-members get-members
              :get-admin get-admin
              :get-forbidden get-forbidden
              :get-reports get-reports
              :get-preview get-preview
              :get-late get-late
              :get-retired get-retired
              :get-confirm get-confirm
              :post-draft post-draft
              :get-restless get-restless
              :get-stuck get-stuck}})
