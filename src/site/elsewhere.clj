(ns site.elsewhere
  (:require [clojure.data.json :as json]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.xml :as xml]
            [site.layout :refer [body-template avatar-url]]
            [site.utils :refer [format-date obfuscate parse-date-string parse-rfc1123]])
  (:import [java.net URI URLEncoder]
           [java.net.http HttpClient HttpRequest HttpResponse$BodyHandlers]
           [java.time Duration]))

(def data-file "src/site/elsewhere.edn")
(def mastodon-rss "https://merveilles.town/@schmudde.rss")
(def mastodon-url "https://merveilles.town/@schmudde")
;; Same endpoint as the <link rel="webmention"> in site.layout/head-template.
(def webmention-endpoint "https://webmention.io/schmud.de/webmention")

;; Fetching

(defn- http-get
  "Body of a GET to url, or nil on any error or non-200 response."
  [url]
  (let [where (first (str/split url #"\?"))] ; for logs: never print the token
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
          (println "elsewhere: HTTP" (.statusCode response) "from" where)))
      (catch Exception e
        (println "elsewhere: fetch failed for" where "-" (.getMessage e))))))

(defn fetch-received
  "Empty without a token."
  []
  (let [token (or (not-empty (System/getenv "WEBMENTION_IO_TOKEN"))
                  (try
                    (some #(second (re-matches #"\s*WEBMENTION_IO_TOKEN\s*=\s*\"?([^\"\s]+)\"?\s*" %))
                          (str/split-lines (slurp ".env")))
                    (catch Exception _ nil)))]
    (if-not token
      (do (println "elsewhere: no WEBMENTION_IO_TOKEN, skipping received webmentions") [])
      (if-let [body (http-get (str "https://webmention.io/api/mentions.jf2?domain=schmud.de"
                                   "&sort-dir=down&per-page=100&token="
                                   (URLEncoder/encode token "UTF-8")))]
        (try (:children (json/read-str body :key-fn keyword))
             (catch Exception e (println "elsewhere: bad webmention.io JSON -" (.getMessage e)) []))
        []))))

(defn fetch-latest-toot
  "The newest post in the Mastodon RSS feed as {:url :html :date}, or nil."
  []
  (when-let [body (http-get mastodon-rss)]
    (try
      (let [child (fn [node tag] (first (filter #(= tag (:tag %)) (:content node))))
            text (fn [node tag] (first (:content (child node tag))))
            root (xml/parse (java.io.ByteArrayInputStream. (.getBytes ^String body "UTF-8")))]
        (when-let [item (child (child root :channel) :item)]
          {:url (text item :link)
           :html (text item :description)
           :date (parse-rfc1123 (text item :pubDate))}))
      (catch Exception e (println "elsewhere: bad Mastodon RSS -" (.getMessage e))))))

;; Shared markup

(defn- time-tag
  "<time> with an mf2 class. s is a date string (EDN, webmention.io) or a java.time date."
  [mf2-class s]
  (when-let [d (if (string? s) (parse-date-string s) s)]
    [:time {:class mf2-class :datetime (if (string? s) s (str d))} (format-date d)]))

(defn- section [title & body]
  [:section.mt5
   [:h2.btf-font title]
   body])

(defn- empty-note [text] [:p.gray.i text])

(defn webmention-form
  "Lets someone whose site doesn't send webmentions tell me about their response to target."
  [target]
  [:section.mt5
   ;; max-width matches Tufte's text column (section > p is 55%), so the button stays on screen.
   [:form {:action webmention-endpoint :method "post" :style "max-width:55%;min-width:18rem;font-size:1.1rem"}
    [:label.db.mb2 {:for "wm-source"}
     "Have you written a " [:a {:href "https://indieweb.org/responses"} "response"]
     " to this? Let me know the URL:"]
    [:div.flex
     [:input#wm-source.input-reset.ba.b--black-20.pa2.flex-auto.mr2.bg-white
      {:type "url" :name "source" :required true :placeholder "https://"}]
     [:input {:type "hidden" :name "target" :value target}]
     [:input.input-reset.ba.b--black-20.bg-near-white.hover-bg-light-gray.pa2.pointer
      {:type "submit" :value "Send Webmention"}]]]])

;; Sections

(defn profiles-section
  [groups]
  (let [profile-link
        (fn [{:keys [name handle url icon] :as link}]
          (let [rel (if (contains? link :rel) (:rel link) "me")]
            [:div.flex.items-baseline
             ;; Fixed-width, muted icon column so the handles line up.
             [:i.tc.mid-gray {:class icon :style "width:1.6rem;flex:none;margin-right:0.6rem;font-size:1.1rem"}]
             [:span
              (if (str/starts-with? url "mailto:")
                ;; A raw string: Hiccup escapes attribute values, which would turn the
                ;; entity-encoded href into literal "&amp;#109;..." and break the link.
                (str "<a href=\"" (obfuscate url) "\"" (when rel (str " rel=\"" rel "\"")) ">"
                     (obfuscate handle) "</a>")
                [:a {:href url :rel rel} handle])
              [:span.mid-gray (if (= name "email") " via " " on ") name]]]))]
    (section "Find me elsewhere"
     ;; Tufte body text size; width:auto overrides Tufte's 55% so lines don't wrap.
     [:table.collapse {:style "width:auto;font-size:1.4rem;line-height:1.9rem"}
      [:tbody
       (for [{:keys [group links]} groups]
         ;; Table rows on wider screens; on phones the label stacks above its links.
         [:tr.db.dt-row-ns
          [:th.db.dtc-ns.tl.v-top.normal.mid-gray.nowrap.pb1.pb3-ns.pr4-ns
           {:style "font-variant:small-caps;letter-spacing:0.04em"}
           (str/lower-case group)]
          [:td.db.dtc-ns.v-top.pb3 (map profile-link links)]])]])))

(defn note-url
  "Absolute permalink of a sent note, for its canonical URL, from :base-url in
  site.base.edn. Send webmentions from this URL, not from /elsewhere/."
  [global-meta id]
  (str (:base-url global-meta) "elsewhere/" id ".html"))

(defn- note-parts
  "The author card, note and In reply to line of a sent note, as siblings so the
  caller can put them straight inside a <section> (Tufte CSS sizes section > p)."
  [{:keys [id date target target-title target-author note]}]
  (list
   [:a.p-author.h-card.dn {:href "https://schmud.de/"}
    [:img.u-photo {:src avatar-url :alt ""}]
    [:span.p-name "David Schmudde"]]
   [:p.e-content.p-name.mv1 note]
   [:p.f5.gray.mv1.lh-copy
    "In reply to " [:a.u-in-reply-to {:href target} target-title]
    (when target-author (str " by " target-author))
    ;; Site-relative, so the link also works under boot dev.
    " · " [:a.u-url.gray {:href (str "/elsewhere/" id ".html")} (time-tag "dt-published" date)]]))

(defn received-section
  "Webmentions from other sites, grouped by which of my pages they're about, most
  recently discussed first. titles maps my canonical URLs to page titles."
  [all-mentions titles]
  (let [verbs {"in-reply-to" "replied"
               "like-of" "liked it"
               "repost-of" "reposted it"
               "bookmark-of" "bookmarked it"
               "mention-of" "mentioned it"
               "rsvp" "RSVPed"}
        host (fn [url] (try (str/replace (.getHost (URI. url)) #"^www\." "") (catch Exception _ url)))
        ;; A page title, else the path without .html, else the home page.
        page-label (fn [url]
                     (or (get titles url)
                         (let [path (str/replace (or url "") #"^https?://(www\.)?schmud\.de/?" "")]
                           (if (str/blank? path) "the home page" (str/replace path #"\.html$" "")))))
        ;; Sending a note's webmentions also notifies schmud.de (the note links
        ;; home); those aren't conversations.
        mentions (remove #(= "schmud.de" (host (:url %))) all-mentions)
        by-target (group-by :wm-target mentions)
        targets (distinct (map :wm-target mentions))
        mention-line
        (fn [{:keys [author url wm-property wm-received published content]}]
          (let [{aname :name aphoto :photo aurl :url} author
                text (some-> content :text str/trim not-empty)]
            [:li.h-cite.flex.items-start.mb2
             (if (str/blank? aphoto)
               [:span.dib.mr2.br-100.bg-light-gray {:style "width:1.4rem;height:1.4rem;flex:none"}]
               [:img.mr2.br-100 {:src aphoto :alt "" :loading "lazy" :style "width:1.4rem;height:1.4rem;flex:none"}])
             [:div.lh-copy
              [:a.p-author.h-card {:href (if (str/blank? aurl) url aurl)}
               (if (str/blank? aname) (host url) aname)]
              ;; A named author gets the site too: "schmudde on lobste.rs".
              [:span.gray (when-not (str/blank? aname) (str " on " (host url)))
               " " (get verbs wm-property "mentioned it") " · "]
              [:a.u-url.gray {:href url} (time-tag "dt-published" (or published wm-received))]
              (when text
                [:span.db.f5.mv1.e-content (if (> (count text) 280) (str (subs text 0 280) "…") text)])]]))]
    (section "Conversations about this site"
     (if (empty? mentions)
       (empty-note "Nothing here right now.")
       (let [page-group (fn [target]
                          [:li.mb4
                           [:a.b {:href target} (page-label target)]
                           [:ul.list.pl0.mt2.f5 (map mention-line (by-target target))]])
             ;; The most recently discussed pages show; the rest fold into a
             ;; <details> toggle (no JavaScript).
             [recent older] (split-at 10 targets)]
         (list
          [:ul.list.pa0.ma0 (map page-group recent)]
          (when (seq older)
            [:details
             [:summary.pointer.gray.mb3 (str "Show " (count older) " more")]
             [:ul.list.pa0.ma0 (map page-group older)]])))))))

(defn toot-section [toot]
  (section "Latest on Mastodon"
   (if-not toot
     (empty-note "Nothing here right now.")
     [:blockquote.h-cite.ml0.pl3.bl.bw2.b--light-gray
      [:div.e-content (:html toot)]
      [:p.f5.gray
       [:a.u-url.gray {:href (:url toot)} (time-tag "dt-published" (:date toot))]]])
   [:p.f5 [:a {:href mastodon-url} "More on Mastodon →"]]))

;; Pages

(defn read-data [] (edn/read-string (slurp data-file)))

(defn render-note
  "The permalink page for one sent note, elsewhere/<id>.html."
  [global-meta {:keys [id target-title note] :as entry}]
  (let [url (note-url global-meta id)
        title (str "Re: " target-title)]
    (body-template global-meta
                   {:title title
                    :description note
                    :canonical-url url
                    :og-type "article"}
                   ;; article > section > p, like posts (site.core/article-template),
                   ;; so Tufte CSS gives the same margins.
                   [:article.h-entry {:id id}
                    [:header [:h1.btf-font title]]
                    [:section (note-parts entry)]
                    (webmention-form url)
                    [:section [:p.f5 [:a {:href "/elsewhere/"} "← All conversations elsewhere"]]]])))

(defn render [{global-meta :meta entries :entries}]
  (let [{:keys [profiles sent]} (read-data)
        titles (into {} (map (juxt :canonical-url :title) entries))
        page-url (str (:base-url global-meta) "elsewhere/")
        ;; One sent note as an h-entry. A <section>, so its paragraphs are
        ;; section > p and get Tufte's text width, like the note pages.
        note-entry (fn [{:keys [id] :as entry}]
                     [:section.h-entry.pv2 {:id id} (note-parts entry)])
        sent-section (section "Conversations I've joined"
                              (if (empty? sent)
                                (empty-note "Nothing yet.")
                                (map note-entry (reverse (sort-by :date sent)))))]
    (body-template global-meta
                   {:title "Elsewhere"
                    :description "Where else to find David Schmudde, and conversations across the IndieWeb."
                    :canonical-url page-url
                    :og-type "website"}
                   [:article
                    [:h1.btf-font "Elsewhere"]
                    [:p "Conversations I've had across the web, and where else you can find me. "
                     "Replies to my posts arrive by " [:a {:href "https://indieweb.org/Webmention"} "webmention"] "."]
                    (profiles-section profiles)
                    sent-section
                    (received-section (fetch-received) titles)
                    (toot-section (fetch-latest-toot))
                    (webmention-form page-url)])))
