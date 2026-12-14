(ns site.core
  (:require [clojure.string]
            [hiccup.page :as page]
            [site.layout :refer [body-template extract-image avatar-url]]
            [site.timeline :as timeline]
            [site.utils :refer [format-date iso-date make-snippet same-as]]
            [ring.mock.request :as mock]))

(defn tags->links [tags]
  [:ul.list.dib.ma0.pa0 {:class "tags"}
   (map (fn [tag] [:li.dib.mr2.f5
                   [:a.link.dim.no-tufte-underline {:href (str "/tags/" tag ".html")}
                    "&nbsp;#" [:span.p-category tag]]]) tags)])

(defn list-posts [posts]
  [:ul.list
   (for [post posts]
     [:li
      [:a {:href (:permalink post)} (:title post)]
      "&nbsp;"
      [:time.f5 {:datetime (iso-date (:date-published post))}
       (format-date (:date-published post))]])])

(defn list-posts-with-metadata [posts]
  [:ul.list.pl0
   (for [post posts]
     [:li.mb4
      [:strong [:a {:href (:permalink post)} (:title post)]]
      [:div.pl2
       [:span.f5 [:i.fa.fa-calendar.mr2]
        [:time {:datetime (iso-date (:date-published post))}
         (format-date (:date-published post))]]
       "&nbsp;"
       [:span.f5 "&nbsp;" [:i.fa.fa-tags.mr2] (tags->links (:tags post))]]
      [:div.pl2.db.lh-copy.measure (:description post)]])])

(defn time-template
  "A <time> element. `mf2-class` is the microformats class: dt-published (default) or dt-updated."
  ([time] (time-template time "dt-published"))
  ([time mf2-class]
  [:time {:class mf2-class
          :datetime (iso-date time)
          :itemprop (if (= mf2-class "dt-updated") "dateModified" "datePublished")} (format-date time)]))

(defn hidden-published-template
  "Hidden dt-published / datePublished, for pages that don't show their publish date."
  [{:keys [date-published]}]
  (when date-published
    [:time.dt-published.dn {:datetime (iso-date date-published)
                            :itemprop "datePublished"}]))

(defn hidden-updated-template
  "Hidden dt-updated / dateModified for a post, only when it was modified after it was published."
  [{:keys [date-published date-modified]}]
  (when (and date-published date-modified (.after date-modified date-published))
    [:time.dt-updated.dn {:datetime (iso-date date-modified)
                          :itemprop "dateModified"}]))

(defn syndication-links
  "\"Also posted on …\" line for copies of a post elsewhere, from the `syndication:` frontmatter list.
  A u-syndication link to https://news.indieweb.org/en lets the post be submitted to IndieNews."
  [urls]
  (when (seq urls)
    [:p.f5.mt4
     [:i.far.fa-newspaper.mr2]
     "Also posted on "
     (interpose ", "
                (for [url urls]
                  [:a.u-syndication {:href url}
                   (if (re-find #"news\.indieweb\.org" url)
                     "IndieNews"
                     (.getHost (java.net.URI. url)))]))]))

(def site-url "https://schmud.de/")

(defn schema-dot-org-metadata
 "schema.org. Note: the author link doubles as the post's microformats p-author h-card.
  On a ProfilePage the author is also the page's mainEntity."
  [{:keys [canonical-url description keywords in-language content schema-type]}]
  (list
   [:span.dn {:itemprop (if (= schema-type "ProfilePage") "author mainEntity" "author")
              :itemscope "itemscope" :itemtype "https://schema.org/Person"}
    [:a.p-author.h-card {:href site-url :itemprop "url"}
     [:img.u-photo {:src avatar-url :alt "" :itemprop "image"}]
     [:span.p-name {:itemprop "name"} "David Schmudde"]]
    (for [url same-as] [:link {:itemprop "sameAs" :href url}])]
   [:span {:itemprop "publisher" :itemscope "itemscope" :itemtype "https://schema.org/Organization"}
    [:meta {:itemprop "name" :content "Beyond the Frame"}]
    [:link {:itemprop "url" :href site-url}]
    [:link {:itemprop "logo" :href (str site-url "img/btf-logo.svg")}]]
   (when canonical-url
     (list [:link {:itemprop "url" :href canonical-url}]
           [:link {:itemprop "mainEntityOfPage" :href canonical-url}]))
   (when-let [img (extract-image content)]
     [:link {:itemprop "image" :href (str site-url (subs img 1))}]) ; img starts with "/"
   (when description [:meta {:itemprop "description" :content description}])
   (when keywords [:meta {:itemprop "keywords" :content keywords}])
   (when in-language [:meta {:itemprop "inLanguage" :content in-language}])))

(defn schema-dot-org-book-metadata
  "schema.org itemReviewed Book for a book review, from its book-* frontmatter."
  [{:keys [title book-author book-published book-isbn]}]
  [:span {:itemprop "itemReviewed" :itemscope "itemscope" :itemtype "https://schema.org/Book"}
   [:meta {:itemprop "name" :content title}]
   (for [author (clojure.string/split (str book-author) #",\s*")]
     [:span {:itemprop "author" :itemscope "itemscope" :itemtype "https://schema.org/Person"}
      [:meta {:itemprop "name" :content author}]])
   (when book-published
     [:meta {:itemprop "datePublished" :content (iso-date book-published)}])
   (when-not (clojure.string/blank? (str book-isbn))
     [:meta {:itemprop "isbn" :content (str book-isbn)}])])

(defn article-template [post]
  (let [timeline (timeline/make-timeline-for-post (:permalink post))
        ;; Only pages with `book-author` frontmatter get schema.org Review/Book markup.
        ;; Book pages without it (e.g. the "Taste of" or books w/o) stay BlogPosting.
        review? (some? (:book-author post))
        ;; `schema-type: ProfilePage` in frontmatter marks a page about me (the About page).
        profile? (= (:schema-type post) "ProfilePage")]
    [:article.h-entry {:itemscope "itemscope"
                       :itemtype (cond review? "http://schema.org/Review"
                                       profile? "https://schema.org/ProfilePage"
                                       :else "http://schema.org/BlogPosting")}
     (schema-dot-org-metadata post)
     (when review? (schema-dot-org-book-metadata post))
     [:header
      [:a.u-url {:href (:permalink post) :title (:title post)}
       [:h1.btf-font.p-name {:itemprop "headline"} (:title post)]]
      (when (= (:type post) "post")
        [:div.btf-font
         [:i.mr2 {:class "fa fa-calendar"}] "&nbsp;"
         (time-template (:date-published post))
         (hidden-updated-template post)
         [:span.ml4 [:i {:class "fa fa-tags"}] "&nbsp;"] (tags->links (:tags post))])
      ;; Book reviews and static pages show no date line, so their dates are hidden markup.
      ;; Static pages already show "Last Updated" (dt-updated) at the bottom.
      (when-not (= (:type post) "post")
        (list (hidden-published-template post)
              (when-not (= (:type post) "page") (hidden-updated-template post))))]
     [:section.e-content {:role "main" :itemprop (cond review? "reviewBody"
                                                       profile? "text"
                                                       :else "articleBody")}
      (:content post)
      (when timeline
        [:div.embedded-timeline
         [:h1 "Timeline"]
         [:p "Events from this post have been added to a " [:a {:href "/timeline.html" :title "The history of information"} "timeline"] " of significant events in the history of information."
          timeline]])]
     (syndication-links (:syndication post))
     (when (= (:type post) "page") [:div [:span "Last Updated: "]
                                  (time-template (:date-modified post) "dt-updated")])]))

(defn article-template-abbreviated
  "A teaser for the programs index. No schema.org or microformats markup: it's a preview,
  and the full post carries the metadata."
  [post]
  [:article
   [:header
    [:a {:href (:permalink post) :title (:title post)}
     [:h1.btf-font (:title post)]]
    (when (= (:type post) "post")
      [:div
       [:i.mr2 {:class "fa fa-calendar"}] "&nbsp;"
       [:time {:datetime (iso-date (:date-published post))} (format-date (:date-published post))]
       [:span.ml4 [:i {:class "fa fa-tags"}] "&nbsp;"] (tags->links (:tags post))])]
   [:section {:role "main"}
    (make-snippet (:content post))
    [:p "..."]
    [:p "Read the complete post, " [:a {:href (:permalink post) :title (:title post)} [:i (:title post)]] " &rarr;"]]])

(defn render-book-pages [{global-meta :meta book-review :entry}]
  (let [content [:div (article-template book-review)]]
    (body-template global-meta book-review content)))

(defn render-post-pages [{global-meta :meta post :entry}]
  (let [content [:div (article-template post)]]
    (body-template global-meta post content)))

(def tag-definitions
  {:doing "Implementation Details and Useful Ideas"
   :sts "Science and Technology Studies"
   :personal "My Experiences and Comrades"
   :informatics "Informatics and Computer Science"
   :suchness "The Essence of Living"
   :tools "Useful Software"
   :review "Book Reviews"
   :clojure "Clojure Tutorials and Programs"})

(defn render-tag-pages [{global-meta :meta tag :entry posts :entries}]
  (let [num-of-posts (count posts)
        first-half (+ (quot num-of-posts 2) (rem num-of-posts 2))
        tag (assoc tag :canonical-url (str (:base-url global-meta) "tags/" (:tag tag) ".html"))
        content [:div.cf
                 [:h1.tc (str "Posts Tagged As #" (:tag tag) )]
                 [:h2.tc ((keyword (:tag tag)) tag-definitions)]
                 [:div.pv3
                  [:section.ph1.fl.w-100.w-50-ns
                   [:div
                    (list-posts-with-metadata (take first-half posts))]]
                  [:section.ph1.fl.w-100.w-50-ns
                   [:div
                    (list-posts-with-metadata (drop first-half posts))]]]]]
    (body-template global-meta tag content)))

(defn render-programs-index-page [{global-meta :meta collection-meta :entry posts :entries}]
  (let [landing-page-post (assoc (first posts) :type "post")
        content [:div
                 (article-template-abbreviated landing-page-post)
                 [:section {:id "old-posts"}
                  [:h2 "Other Posts About Clojure"]
                  [:p [:i.fas.fa-rss]
                   "&nbsp; Subscribe to the "
                   [:a {:href "/btf-clojure-feed.rss"} "RSS feed "]
                   "for the latest on Clojure"]
                  [:div (list-posts-with-metadata posts)]]]]
    (body-template global-meta collection-meta content)))

(defn render-index-page [{global-meta :meta collection-meta :entry posts :entries}]
  (let [landing-page-post (assoc (first posts) :type "post")
        content [:div
                 (article-template landing-page-post)
                 [:section {:id "old-posts"}
                  [:h2 "Old Posts"]
                  (list-posts posts)]]]
    (body-template global-meta collection-meta content)))

(comment

  (mock/request :get "http://localhost:3000/")

  {:protocol "HTTP/1.1", :server-port 3000, :server-name "localhost", :remote-addr "127.0.0.1", :uri "/", :scheme :http, :request-method :get, :headers {"host" "localhost:3000"}}



  (def global-data {:base-url "https://schmud.de/"
                    :site-title "Beyond the Frame"
                    :description "The metaphysics of information, art, and narrative"
                    :author "David Schmudde"})
  (def post-data {:canonical-url "✓" :title "✓" :description "✓" :tags ["tag-a" "tag-b"] :cotnent "<body><p>lorem ipsum</p><img src=\"/img/test.png\"></body>"})
  (def tag-data {:canonical-url "✓" :title "✓" :description "✓" :tag "tag-a" :content "<body><p>tags</p></body>"})

  (->> (prn-str #inst "2020-05-11")
       (clojure.edn/read-string)
       (.format (java.text.SimpleDateFormat. "yyyy")))

  (render-post-pages {:meta global-data :entry post-data})

  (render-tag-pages {:meta global-data :entry tag-data :entries [{:permalink "http"
                                                                  :title "Post 1"
                                                                  :date-published (->> (prn-str #inst "2022-05-11")
                                                                                       (clojure.edn/read-string))
                                                                  :tags ["tag-a"]
                                                                  :description "The first post"}
                                                                 {:permalink "http"
                                                                  :title "Post 2"
                                                                  :date-published (->> (prn-str #inst "2020-05-11")
                                                                                       (clojure.edn/read-string))
                                                                  :tags ["tag-a"]
                                                                  :description "The second post"}
                                                                 {:permalink "http"
                                                                  :title "Post 2"
                                                                  :date-published (->> (prn-str #inst "2020-05-11")
                                                                                       (clojure.edn/read-string))
                                                                  :tags ["tag-a"]
                                                                  :description "The second post"}
                                                                 ]})


  (render-index-page {:meta global-data :entry nil :entries [post-data post-data post-data]})

  (spit "temp.html" (render-index-page {:meta global-data :entry nil :entries [post-data post-data post-data]}))


  (def xxx "It’s a small world. <img src=\"/img/2020-04-26-ambient-church/live-quadraphonic.jpg\" alt=\"LIVE Quadraphonic album cover\" /><br />")
  (re-find #"<img src=\"\/img[\w\d\s\/-]+.[\w\d]+\"" xxx)
  (->> (re-find #"<img src=\"\/img[\w\d\s\/-]+.[\w\d]+\"" xxx) (re-find #"\/img[\w\d\s\/-]+.[\w\d]+"))

  (re-find (re-pattern "<p>(.*?)</p>")
           "<p>Lorem ipsum dolor sit amet, consectetur adipiscing elit et dolore magna aliqua. Ut enim ad minim veniam.</p>
<p>Quis nostrud exercitation ullamco laboris nisi ut aliquip ex ea commodo consequat. Sunt in culpa qui officia deserunt mollit anim id est laborum.</p>"))
