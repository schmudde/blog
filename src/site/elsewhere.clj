(ns site.elsewhere
  "The /elsewhere/ page: where else to find me, webmentions sent and received,
  and my latest Mastodon post. Received mentions and the toot are fetched at
  build time; a failed fetch leaves its section empty rather than failing the build."
  (:require [clojure.data.json :as json]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.xml :as xml]
            [site.layout :refer [body-template avatar-url]])
  (:import [java.net URI URLEncoder]
           [java.net.http HttpClient HttpRequest HttpResponse$BodyHandlers]
           [java.time Duration OffsetDateTime ZonedDateTime]
           [java.time.format DateTimeFormatter]))

(def data-file "src/site/elsewhere.edn")
(def mastodon-rss "https://merveilles.town/@schmudde.rss")
(def mastodon-url "https://merveilles.town/@schmudde")

;; Fetching

(defn- http-get
  "Body of a GET to url, or nil on any error or non-200 response."
  [url]
  (try
    (let [client (-> (HttpClient/newBuilder)
                     (.connectTimeout (Duration/ofSeconds 10))
                     (.followRedirects java.net.http.HttpClient$Redirect/NORMAL)
                     (.build))
          request (-> (HttpRequest/newBuilder (URI. url))
                      (.timeout (Duration/ofSeconds 10))
                      (.header "User-Agent" "schmud.de site build")
                      (.build))
          response (.send client request (HttpResponse$BodyHandlers/ofString))]
      (if (= 200 (.statusCode response))
        (.body response)
        (do (println "elsewhere: HTTP" (.statusCode response) "from" (first (str/split url #"\?")))
            nil)))
    (catch Exception e
      (println "elsewhere: fetch failed for" (first (str/split url #"\?")) "-" (.getMessage e))
      nil)))

(defn- webmention-token
  "WEBMENTION_IO_TOKEN from the environment, else from a line in .env."
  []
  (or (not-empty (System/getenv "WEBMENTION_IO_TOKEN"))
      (try
        (some->> (slurp ".env")
                 str/split-lines
                 (some #(second (re-matches #"\s*WEBMENTION_IO_TOKEN\s*=\s*\"?([^\"\s]+)\"?\s*" %))))
        (catch Exception _ nil))))

(defn fetch-received
  "All webmentions webmention.io holds for schmud.de, newest first. Empty without a token."
  []
  (if-let [token (webmention-token)]
    (if-let [body (http-get (str "https://webmention.io/api/mentions.jf2?domain=schmud.de"
                                 "&sort-dir=down&per-page=100&token="
                                 (URLEncoder/encode token "UTF-8")))]
      (try (:children (json/read-str body :key-fn keyword))
           (catch Exception e (println "elsewhere: bad webmention.io JSON -" (.getMessage e)) []))
      [])
    (do (println "elsewhere: no WEBMENTION_IO_TOKEN, skipping received webmentions") [])))

(defn- xml-text [node tag]
  (some #(when (= tag (:tag %)) (first (:content %))) (:content node)))

(defn fetch-latest-toot
  "The newest post in the Mastodon RSS feed as {:url :html :date}, or nil."
  []
  (when-let [body (http-get mastodon-rss)]
    (try
      (let [root (xml/parse (java.io.ByteArrayInputStream. (.getBytes ^String body "UTF-8")))
            channel (first (filter #(= :channel (:tag %)) (:content root)))
            item (first (filter #(= :item (:tag %)) (:content channel)))]
        (when item
          {:url (xml-text item :link)
           :html (xml-text item :description)
           :date (some-> (xml-text item :pubDate)
                         (ZonedDateTime/parse DateTimeFormatter/RFC_1123_DATE_TIME))}))
      (catch Exception e (println "elsewhere: bad Mastodon RSS -" (.getMessage e)) nil))))

;; Dates

(def ^:private human-date (DateTimeFormatter/ofPattern "MMMM dd, yyyy"))

(defn- parse-ts
  "A java.time date from an ISO timestamp (webmention.io) or yyyy-MM-dd (EDN), or nil."
  [s]
  (when (string? s)
    (try (OffsetDateTime/parse s)
         (catch Exception _
           (try (.atStartOfDay (java.time.LocalDate/parse s))
                (catch Exception _ nil))))))

(defn- time-tag [mf2-class s]
  (when-let [d (if (string? s) (parse-ts s) s)]
    [:time {:class mf2-class :datetime (if (string? s) s (str d))} (.format human-date d)]))

;; Sections

(defn- section [title & body]
  [:section.mt5
   [:h2.btf-font title]
   body])

(defn- empty-note [text] [:p.gray.i text])

(defn profiles-section [profiles]
  (section "Find me elsewhere"
   [:ul.list.pa0.ma0.mw6
    (for [{:keys [name handle url icon] :as p} profiles
          :let [rel (if (contains? p :rel) (:rel p) "me")]]
      [:li.mb3
       [:a.no-tufte-underline.link.near-black.hover-bg-near-white.db.ba.b--black-20.br3.pa3.flex.items-center
        {:href url :rel rel}
        [:i.f3.w2.tc.mr3 {:class icon}]
        [:span.flex-auto [:span.b name] [:span.db.f6.gray handle]]]])]))

(defn- hidden-author []
  [:a.p-author.h-card.dn {:href "https://schmud.de/"}
   [:img.u-photo {:src avatar-url :alt ""}]
   [:span.p-name "David Schmudde"]])

(defn note-path
  "Site-relative path of a sent note, for links (works under boot dev too)."
  [id]
  (str "/elsewhere/" id ".html"))

(defn note-url
  "Absolute permalink of a sent note, for its canonical URL, from :base-url in
  site.base.edn. Send webmentions from this URL, not from /elsewhere/."
  [global-meta id]
  (str (:base-url global-meta) "elsewhere/" id ".html"))

(defn- note-parts
  "The author card, note and Re: line of a sent note, as siblings so the caller
  can put them straight inside a <section> (Tufte CSS sizes section > p)."
  [{:keys [id date target target-title target-author note]}]
  (list
   (hidden-author)
   [:p.e-content.p-name.mv1 note]
   [:p.f6.gray.mv1
    "In reply to " [:a.u-in-reply-to {:href target} target-title]
    (when target-author (str " by " target-author))
    " · " [:a.u-url.gray {:href (note-path id)} (time-tag "dt-published" date)]]))

(defn- note-entry
  "One sent note as an h-entry, for the /elsewhere/ list."
  [{:keys [id] :as entry}]
  [:article.h-entry.mb4 {:id id} (note-parts entry)])

(defn sent-section [sent]
  (section "Conversations I've joined"
   (if (empty? sent)
     (empty-note "Nothing yet.")
     (map note-entry (reverse (sort-by :date sent))))))

(def ^:private verbs
  {"in-reply-to" "replied to"
   "like-of" "liked"
   "repost-of" "reposted"
   "bookmark-of" "bookmarked"
   "mention-of" "mentioned"
   "rsvp" "RSVPed to"})

(defn- short-target
  "Readable label for one of my URLs: the path without .html, or the home page."
  [url]
  (let [path (str/replace (or url "") #"^https?://(www\.)?schmud\.de/?" "")]
    (if (str/blank? path) "the home page" (str/replace path #"\.html$" ""))))

(defn- host [url]
  (try (str/replace (.getHost (URI. url)) #"^www\." "") (catch Exception _ url)))

(defn received-section [mentions]
  (section "Conversations about this site"
   (if (empty? mentions)
     (empty-note "Nothing here right now.")
     [:ul.list.pa0.ma0
      (for [{:keys [author url wm-property wm-target wm-received published content]} mentions
            :let [{aname :name aphoto :photo aurl :url} author
                  who (if (str/blank? aname) (host url) aname)]]
        [:li.h-cite.mb3.flex.items-start
         (if (str/blank? aphoto)
           [:span.dib.w2.h2.mr3.br-100.bg-light-gray]
           [:img.w2.h2.mr3.br-100 {:src aphoto :alt "" :loading "lazy"}])
         [:div
          [:a.p-author.h-card.b {:href (if (str/blank? aurl) url aurl)} who]
          " " (get verbs wm-property "mentioned") " "
          [:a {:href wm-target} (short-target wm-target)]
          (when-let [text (some-> content :text str/trim not-empty)]
            [:span.db.f6.mv1.e-content (if (> (count text) 280) (str (subs text 0 280) "…") text)])
          [:span.db.f6.gray
           [:a.u-url.gray {:href url} (host url)]
           " · " (time-tag "dt-published" (or published wm-received))]]])])))

(defn toot-section [toot]
  (section "Latest on Mastodon"
   (if-not toot
     (empty-note "Nothing here right now.")
     [:blockquote.h-cite.ml0.pl3.bl.bw2.b--light-gray
      [:div.e-content (:html toot)]
      [:p.f6.gray
       [:a.u-url.gray {:href (:url toot)} (time-tag "dt-published" (:date toot))]]])
   [:p.f6 [:a {:href mastodon-url} "More on Mastodon →"]]))

;; Pages

(defn read-data [] (edn/read-string (slurp data-file)))

(defn render-note
  "The permalink page for one sent note, elsewhere/<id>.html."
  [global-meta {:keys [id target-title note] :as entry}]
  (body-template global-meta
                 {:title (str "Re: " target-title)
                  :description note
                  :canonical-url (note-url global-meta id)
                  :og-type "article"}
                 ;; article > section > p, like posts (site.core/article-template),
                 ;; so Tufte CSS gives the same margins.
                 [:article.h-entry {:id id}
                  [:header [:h1.btf-font (str "Re: " target-title)]]
                  [:section (note-parts entry)]
                  [:section [:p.f6 [:a {:href "/elsewhere/"} "← All conversations elsewhere"]]]]))

(defn render [{global-meta :meta}]
  (let [{:keys [profiles sent]} (read-data)]
    (body-template global-meta
                   {:title "Elsewhere"
                    :description "Where else to find David Schmudde, and conversations across the IndieWeb."
                    :canonical-url (str (:base-url global-meta) "elsewhere/")
                    :og-type "website"}
                   [:article
                    [:h1.btf-font "Elsewhere"]
                    [:p "Conversations I've had across the web, and where else you can find me. "
                     "Replies to my posts arrive by " [:a {:href "https://indieweb.org/Webmention"} "webmention"] "."]
                    (profiles-section profiles)
                    (sent-section sent)
                    (received-section (fetch-received))
                    (toot-section (fetch-latest-toot))])))
