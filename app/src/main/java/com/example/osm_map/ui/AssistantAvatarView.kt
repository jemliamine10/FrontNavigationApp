package com.example.osm_map.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.animation.ValueAnimator
import android.util.AttributeSet
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import androidx.core.graphics.toColorInt
import com.example.osm_map.R
import kotlin.math.sin
import kotlin.random.Random

/**
 * Mascotte "Rytle" v3 -- orbe bleu, remplace le personnage boîte en carton
 * de la version précédente.
 *
 * Historique (voir session_progress_notes.md pour le détail complet) :
 * v1 "smiley orange" jugé trop générique -> v2 boîte-mascotte "mignonne" à
 * visage (yeux/sourcils/bouche) jugée "médiocre" à son tour -> v3 (ici) :
 * un orbe façon Siri/Google Assistant plutôt qu'un personnage à visage,
 * décision prise après une discussion explicite sur la sécurité au volant
 * (NHTSA : une animation continue sans lien avec la conduite doit être
 * désactivée pendant la conduite) et sur l'exemple Duolingo demandé par
 * l'utilisateur (l'assistant "arrive", dit bonjour, puis se range dans un
 * coin, discret, le temps de la conduite).
 *
 * v3.1 : la première passe faisait onduler le contour ("blob" organique,
 * cercle qui se déforme) -- retour direct de l'utilisateur : "l'orbe n'a
 * aucune dimension" (le dégradé était trop progressif pour lire comme un
 * volume) et "je le veux parfaitement rond, comme une bille de verre". Le
 * contour est donc redevenu un cercle géométrique exact en permanence (la
 * respiration fait juste varier son rayon, ce qui reste rond à tout
 * instant) ; l'ondulation de contour et toute sa machinerie (Catmull-Rom,
 * Path, phases aléatoires) ont été retirées plutôt que laissées mortes dans
 * le fichier. L'effet de volume vient maintenant du dégradé lui-même
 * (spéculaire net -> bleu de marque -> bleu très foncé) plus un
 * contre-point d'occultation ambiante dans le coin opposé à la lumière, et
 * deux reflets superposés (halo doux + point net) comme sur une bille de
 * verre. Cette passe ajoute aussi un signal visuel dédié pour la parole
 * (setSpeaking) : des ondes qui partent de l'orbe pendant qu'il parle,
 * demandées explicitement pour distinguer "parle" de "écoute" (jusqu'ici,
 * setSpeaking ne faisait que couper les anneaux d'écoute, sans rien
 * afficher à la place).
 *
 * v3.2 : demande directe "je veux une sorte d'aura autour de l'orbe". La
 * lueur existante (glowPaint) était en réalité un bloom resserré, collé au
 * bord de l'orbe -- pas ce qu'on appellerait une "aura". Ajout d'une
 * nouvelle couche (auraPaint), dessinée en tout premier (donc la plus
 * "loin derrière"), avec un dégradé radial à plusieurs paliers de
 * transparence (0 -> 40% -> 72% -> 100%) pour un halo qui se lit comme un
 * nuage de lumière plutôt qu'un cercle net, et un rayon nettement plus
 * grand que le bloom existant (jusqu'à ~2.3x le rayon de l'orbe en mode
 * expressif, contre ~1.9x pour le bloom serré). Un piège identifié avant
 * d'écrire le code : le rayon de l'aura ne peut pas dépasser la moitié de
 * la taille de la vue elle-même, sous peine d'être rogné par le parent
 * (ViewGroup.clipChildren, vrai par défaut) -- systématiquement plafonné
 * via `.coerceAtMost(size / 2f * 0.96f)`. Comme l'écran de login est
 * l'endroit où cette aura compte vraiment (nouveau fond sombre), la boîte
 * de la vue y est passée de 124dp à 200dp dans activity_login.xml -- ce qui
 * agrandit légèrement l'orbe lui-même au passage (rayon proportionnel à la
 * taille de la vue, comme pour l'ancien passage 96dp -> 124dp) et donne
 * surtout à l'aura la place de vraiment se déployer. Le contexte "ancré"
 * (MainActivity, boîte fixe 64dp) n'a pas été touché : l'aura y reste
 * disponible mais automatiquement plus petite et plus discrète (plafond +
 * multiplicateur réduits), cohérent avec la règle de sécurité déjà en place
 * pour ce mode. L'aura respire légèrement avec le reste de l'orbe (jamais
 * en mode docked) et gagne un peu d'intensité pendant l'écoute/la parole.
 *
 * Rive a été envisagé (state machine interactive, runtime gratuit) mais mis
 * de côté pour cette itération : produire un fichier .riv demande l'éditeur
 * Rive (un outil desktop externe) que cette session ne peut pas piloter --
 * ça ne peut pas être fait ici sans cet outil. Cette v3 obtient un résultat
 * comparable (orbe animé, pop d'entrée, anneaux d'écoute, ondes de parole,
 * mode calme ancré) en Canvas pur, comme la v1/v2 : aucune dépendance
 * nouvelle, aucun poids ajouté, et ça reste 100% côté Odroid (écran) --
 * zéro impact sur le Jetson. Si l'intégration Rive est reprise plus tard
 * (un .riv fourni par l'utilisateur ou fait avec un tiers), cette classe
 * peut être remplacée sans toucher aux appelants : l'API publique
 * (setSpeaking/setConnected) ne change pas, et les nouvelles méthodes
 * (playPopIn/setListening/setDocked) décrivent déjà le contrat que la
 * vraie intégration Rive devrait respecter.
 *
 * v3.3 : retour utilisateur direct "l'orbe ne bouge pas du tout pendant que
 * la carte est affichée" -- le mode docked (v3.2 ci-dessus) coupait toute
 * respiration, et rien ne branchait setListening()/pulseManeuver() sur la
 * carte, donc l'orbe y restait un cercle totalement figé (glow fixe) sauf
 * pendant que l'assistant parle. Plutôt que de rallumer une respiration
 * continue (ce que la règle NHTSA de DESIGN.md déconseille explicitement
 * pendant la conduite), option choisie explicitement parmi trois proposées
 * à l'utilisateur : un anneau unique, non bouclé (pulseManeuver()), joué
 * uniquement quand une nouvelle instruction de navigation arrive pour de
 * vrai (MainActivity.handleNavigationUpdate, sur changement réel de
 * current_step_index -- jamais à chaque tick GPS). Le mouvement reste donc
 * entièrement dépendant d'un événement de conduite réel, jamais gratuit ni
 * continu -- cohérent avec la règle déjà en place plutôt qu'une exception
 * à son sujet.
 *
 * v4 (15-16/09/2026) — rebrand RouteMate : remplacement de l'orbe par la
 * mascotte (loutre courrier, casquette teal, badge corail), demandé
 * explicitement après un troisième aller-retour design ("Canva" jugé plat
 * et enfantin, l'orbe lui-même finalement pas aimé non plus). Décisions :
 *  - L'ARCHITECTURE D'ANIMATION N'A PAS CHANGÉ : respiration, pop-in,
 *    anneaux d'écoute, ondes de parole, pulsation de manoeuvre, gating
 *    docked/expressif -- tout reste piloté exactement comme avant (même
 *    API publique, mêmes déclencheurs, même règle NHTSA). Seul le CORPS de
 *    l'orbe (dégradé sphère + occultation + reflets spéculaires) est
 *    remplacé par un bitmap pré-rendu de la mascotte (visage), sélectionné
 *    selon l'état (idle / listening / speaking) -- trois PNG transparents
 *    (res/drawable-nodpi/mascot_idle|listening|speaking.png), rendus une
 *    fois à partir du concept SVG (même géométrie que la feuille de concept
 *    partagée avec l'utilisateur) plutôt que dessinés en Canvas ici : la
 *    fourrure/dégradés/ombres du personnage sont bien plus simples à obtenir
 *    fidèles depuis un rendu vectoriel figé que reconstruits en primitives
 *    Canvas, et rien n'empêche de les remplacer plus tard par un rendu
 *    vectoriel animé (Rive, cf. note v3 ci-dessus) sans toucher à cette
 *    classe au-delà de la sélection du bitmap.
 *  - Halo/aura, lueur, anneaux, ondes et pulsation de manoeuvre restent des
 *    couches Canvas (gradients/cercles) -- inchangées dans leur logique,
 *    seulement re-teintées du bleu de marque (#1565C0) vers le teal du
 *    rebrand (#007377, aligné sur brand/brand_on_dark dans colors.xml).
 *  - État déconnecté : l'ancien dégradé grisé (colorDim/colorDimDark) est
 *    remplacé par un filtre de désaturation (ColorMatrix) appliqué au
 *    bitmap -- même intention ("la mascotte perd ses couleurs quand la
 *    liaison est coupée"), transposée à un bitmap plutôt qu'à un dégradé.
 *  - Occultation ambiante et reflets spéculaires (occlusionPaint/
 *    highlightPaint/hotspotPaint) retirés : ces couches simulaient le
 *    volume d'une sphère lisse, qui n'a plus de sens sur un visage déjà
 *    ombré dans le bitmap lui-même.
 *
 * v5 (16/09/2026) — corps entier sur l'écran de connexion. Retour direct de
 * l'utilisateur : sur CET écran précisément (pas ailleurs), il veut voir le
 * personnage en entier (casquette, gilet, colis tenu, queue), pas seulement
 * le visage -- l'écran de login est déjà le seul endroit "expressif" (non
 * docked, boîte large 170x300dp après cette passe, cf. activity_login.xml),
 * donc le corps entier y a la place, contrairement au coin ancré 64dp de la
 * carte où seul un visage reste lisible. D'où la distinction déjà utile de
 * isDocked, réutilisée pour choisir le JEU de bitmaps plutôt qu'une nouvelle
 * option :
 *  - isDocked  == true  (carte)  -> bitmaps visage seules (mascotIdle/
 *    Listening/Speaking, inchangées depuis v4), cadrées en carré autour du
 *    rayon comme avant.
 *  - isDocked  == false (login)  -> bitmaps corps entier (mascotBodyIdle/
 *    Listening/Speaking, même rig que la feuille de concept publiée --
 *    casquette/gilet/colis/queue), "contain-fit" dans TOUTE la vue en
 *    conservant leurs proportions réelles (pas d'étirement) et ancrées en
 *    bas -- le personnage se tient sur le sol plutôt que d'être centré
 *    verticalement comme l'était l'ancien orbe. L'ombre au sol générique
 *    (shadowPaint) est donc sautée dans ce mode : le PNG du corps porte déjà
 *    sa propre ombre portée (voir gradShadow dans le rig), en dessiner une
 *    seconde par-dessus aurait doublé l'effet.
 * `onMeasure` ne force plus un carré (`minOf(w,h)`) : la boîte carrée fixe
 * du contexte docked (MainActivity, 64x64dp) n'en dépendait pas -- elle
 * passe déjà des dimensions égales -- alors que le contexte login a
 * maintenant besoin d'un rectangle vertical pour laisser de la place au
 * corps entier. Aura/lueur/anneaux/ondes/pulsation restent des cercles
 * centrés sur la vue, à l'échelle du plus petit côté (`size = minOf(w,h)`,
 * conservé pour CE calcul) -- inchangés dans leur logique, ils continuent
 * de se lire comme un halo autour du personnage plutôt qu'autour d'un point
 * précis de son corps.
 *
 * v6 (16/09/2026) — idle motion sur l'écran de connexion. Retour direct :
 * l'écran a besoin d'"une sorte d'animation" au-delà de la respiration
 * héritée de l'ère orbe (simple pulsation d'échelle, peu visible sur un
 * personnage qui a maintenant des bras/une queue/un visage). Trois signaux
 * ajoutés, tous continus et légers -- acceptable ici précisément PARCE QUE
 * ce mode n'est jamais docked (voir la garde NHTSA déjà en place ailleurs
 * dans ce fichier, inchangée) :
 *  - Balancement (`sway`) : rotation d'ensemble ±2.5°, pivot aux pieds,
 *    période décorrélée de la respiration (4.6s vs 3.4s) pour ne pas se lire
 *    comme un seul mouvement mécanique.
 *  - Queue (`tailPhase`) : PAS un simple redessin -- le corps a été
 *    re-rendu en DEUX calques distincts (mascotBody*, sans la queue, et
 *    mascotBodyTail, la queue seule), tous deux au même cadrage/pixel exact
 *    (voir mascot-export/body_layers.html) pour rester alignés une fois
 *    composités. La queue tourne seule autour de sa base (constantes
 *    PIVOT_TAIL_X/Y, mesurées une fois lors du rendu du PNG) -- un
 *    balancement sinusoïdal, pas une simple oscillation aller-retour, pour
 *    lire comme une queue vivante plutôt qu'un métronome.
 *  - Clignement (`isBlinking`) : PAS une transformation Canvas -- un
 *    quatrième bitmap (mascotBodyIdleBlink, yeux fermés) permutté brièvement
 *    (~140ms) à intervalle aléatoire (2.6-5.2s, cf. Random déjà utilisé dans
 *    VoiceWaveformView pour la même raison : éviter un pattern mécanique).
 *    Uniquement en idle -- listening/speaking ont déjà leur propre art des
 *    yeux, pas de variante clignée pour ces états.
 * Les trois restent des "détails d'ambiance" continus, jamais un signal
 * d'état (contrairement aux anneaux d'écoute/ondes de parole/pulsation de
 * manoeuvre) -- démarrés/arrêtés exactement comme la respiration (même
 * lifecycle : onAttachedToWindow/onDetachedFromWindow/setDocked), jamais
 * actifs en mode docked.
 *
 * API (inchangée depuis v3.3) :
 *  - setSpeaking(Boolean)  : inchangé dans sa signature, appelé depuis
 *                            onSpeakingChanged -- affiche maintenant des
 *                            ondes sortantes tant que c'est vrai.
 *  - setConnected(Boolean) : inchangé, appelé depuis onStateChanged.
 *  - playPopIn()           : à appeler une fois quand la vue apparaît
 *                            (LoginActivity) -- animation d'entrée "goutte
 *                            qui atterrit" (échelle + écrasement/étirement).
 *  - setListening(Boolean) : anneaux façon Siri, pour "le micro écoute
 *                            activement en ce moment".
 *  - setDocked(Boolean)    : mode "ancré" (carte, pendant la conduite) --
 *                            coupe la respiration continue, ne garde
 *                            qu'une lueur fixe (+ anneaux/ondes, ponctuels,
 *                            qui restent disponibles).
 */
class AssistantAvatarView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    companion object {
        // Base de la queue dans l'espace pixel des bitmaps mascotBody*/
        // mascotBodyTail (426x900) -- mesurée une fois lors du rendu de ces
        // PNG (crop (124,25,377,619) + marge + mise à l'échelle finale,
        // voir mascot-export/body_layers.html), pas recalculable depuis le
        // bitmap seul. À resynchroniser si ces PNG sont re-rendus avec un
        // cadrage différent.
        private const val PIVOT_TAIL_X = 282.65625f
        private const val PIVOT_TAIL_Y = 580.78125f
    }

    private val density = context.resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    // Palette couleur de marque (teal RouteMate) -- alignée sur
    // res/values/colors.xml (brand/brand_dark/brand_on_dark, rebrand du
    // 15/09/2026). Dupliquée en dur ici faute de dépendre d'un Context de
    // ressources garanti dans tous les contextes d'utilisation de cette vue
    // -- à resynchroniser si la palette de colors.xml change à nouveau.
    private val colorCore  = "#00A3A8".toColorInt()
    private val colorBrand = "#007377".toColorInt()
    private val colorDark  = "#005155".toColorInt()
    private val colorDim   = "#9AA5B1".toColorInt()
    private val colorDimDark = "#7A828C".toColorInt()

    private val auraPaint = Paint().apply { isAntiAlias = true }
    private val glowPaint = Paint().apply { isAntiAlias = true }
    private val shadowPaint = Paint().apply { color = "#22000000".toColorInt(); isAntiAlias = true }
    private val ringPaint = Paint().apply {
        isAntiAlias = true; style = Paint.Style.STROKE; color = colorBrand
    }
    private val wavePaint = Paint().apply {
        isAntiAlias = true; style = Paint.Style.STROKE; color = colorCore
    }
    private val maneuverPulsePaint = Paint().apply {
        isAntiAlias = true; style = Paint.Style.STROKE; color = colorCore
    }

    // ── Bitmaps de la mascotte (visage), un par état -- voir la note v4
    // en tête de fichier. Chargés paresseusement (déclenché par le premier
    // onDraw) plutôt qu'en initialiseur de propriété : `resources` (hérité
    // de View) est bien accessible dès le constructeur ici, mais retarder
    // le décodage évite tout travail inutile si la vue n'est jamais dessinée
    // (peu probable, mais sans coût à éviter).
    private val mascotIdle: Bitmap by lazy { BitmapFactory.decodeResource(resources, R.drawable.mascot_idle) }
    private val mascotListening: Bitmap by lazy { BitmapFactory.decodeResource(resources, R.drawable.mascot_listening) }
    private val mascotSpeaking: Bitmap by lazy { BitmapFactory.decodeResource(resources, R.drawable.mascot_speaking) }

    // ── Corps entier -- utilisées uniquement en mode non-docked (login),
    // voir la note v5 en tête de fichier. Même rig que la feuille de concept
    // publiée (casquette, gilet corail, colis tenu, queue) ; un jeu par état
    // pour rester cohérent avec les bitmaps visage (idle/listening/speaking).
    private val mascotBodyIdle: Bitmap by lazy { BitmapFactory.decodeResource(resources, R.drawable.mascot_body_idle) }
    private val mascotBodyIdleBlink: Bitmap by lazy { BitmapFactory.decodeResource(resources, R.drawable.mascot_body_idle_blink) }
    private val mascotBodyListening: Bitmap by lazy { BitmapFactory.decodeResource(resources, R.drawable.mascot_body_listening) }
    private val mascotBodySpeaking: Bitmap by lazy { BitmapFactory.decodeResource(resources, R.drawable.mascot_body_speaking) }
    // Queue seule -- calque indépendant tourné à part (voir la note v6).
    // Rendue avec le même cadrage/pixel exact que les bitmaps ci-dessus,
    // donc ses dimensions intrinsèques leur correspondent trait pour trait.
    private val mascotBodyTail: Bitmap by lazy { BitmapFactory.decodeResource(resources, R.drawable.mascot_body_tail) }

    private val mascotPaint = Paint().apply { isAntiAlias = true; isFilterBitmap = true }
    // Filtre "déconnecté" -- désaturation complète, transposition du dégradé
    // grisé (colorDim/colorDimDark) de l'ancien orbe à un bitmap (voir v4).
    private val mascotDisconnectedPaint = Paint().apply {
        isAntiAlias = true
        isFilterBitmap = true
        colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0.15f) })
    }
    private val mascotDestRect = RectF()

    private var isConnected = true
    private var isSpeaking = false
    private var isListening = false
    private var isDocked = false

    // ── Respiration (rayon qui varie légèrement) -- reste parfaitement rond
    // à tout instant (contrairement à l'ancienne ondulation de contour,
    // retirée -- voir la note de version en tête de fichier). Désactivée en
    // mode docked.
    private var breathe = 0f
    private var breatheAnimator: ValueAnimator? = null

    // ── Idle motion v6 (corps entier du login uniquement -- voir la note en
    // tête de fichier) : balancement d'ensemble, queue indépendante,
    // clignement. Même lifecycle que la respiration ci-dessus (jamais en
    // mode docked).
    private var sway = 0f // -1..1
    private var swayAnimator: ValueAnimator? = null
    private var tailPhase = 0f // 0..1, boucle continue
    private var tailAnimator: ValueAnimator? = null
    private var isBlinking = false
    private val blinkRunnable = object : Runnable {
        override fun run() {
            isBlinking = true
            invalidate()
            postDelayed({ isBlinking = false; invalidate() }, 140L)
            postDelayed(this, 2600L + Random.nextLong(2600L))
        }
    }

    // ── Pop-in : démarre déjà "visible" (popScale = 1) pour qu'un oubli
    // d'appeler playPopIn() n'ait jamais pour effet une vue invisible --
    // playPopIn() rejoue juste l'effet d'entrée par-dessus.
    private var popScale = 1f
    private var popSquashX = 1f
    private var popSquashY = 1f
    private var popAnimator: ValueAnimator? = null

    // ── Anneaux d'écoute façon Siri : 3 anneaux décalés qui s'étendent et
    // s'estompent en boucle tant que isListening est vrai.
    private var ringAnimators: List<ValueAnimator> = emptyList()
    private val ringProgress = floatArrayOf(0f, 0f, 0f)

    // ── Ondes de parole : même principe que les anneaux d'écoute mais plus
    // rapide/rapproché (4 ondes, tempo plus court) et dans la teinte claire
    // (colorCore) pour se distinguer visuellement de l'écoute -- "des ondes
    // qui sortent de l'orbe" pendant que l'assistant parle.
    private var waveAnimators: List<ValueAnimator> = emptyList()
    private val waveProgress = floatArrayOf(0f, 0f, 0f, 0f)

    // ── Pulsation de manoeuvre : un seul anneau, joué une fois, quand une
    // nouvelle instruction de navigation arrive réellement (voir
    // MainActivity.handleNavigationUpdate -- déclenché uniquement quand
    // current_step_index change, jamais à chaque tick GPS puisque ce
    // dernier appelle navigation_update en continu). Distincte des anneaux
    // d'écoute et des ondes de parole ci-dessus (qui bouclent tant qu'un
    // état reste vrai) : ici un événement ponctuel réel, pas un état --
    // donc pas de boucle, un aller simple qui s'éteint de lui-même.
    //
    // C'est la seule source de mouvement en mode docked (carte) par choix
    // explicite, tranché avec l'utilisateur : le retour "l'orbe ne bouge
    // jamais pendant la conduite" et la règle NHTSA déjà actée dans
    // DESIGN.md (pas d'animation continue sans lien avec la conduite) ne
    // sont pas contradictoires tant que le mouvement reste lié à un
    // événement de conduite réel plutôt que d'être une respiration
    // gratuite -- l'option retenue explicitement, parmi d'autres proposées
    // (respiration continue allégée, pulsation sur chaque tick GPS), est
    // la plus conservatrice des trois.
    private var maneuverPulseAnimator: ValueAnimator? = null
    private var maneuverPulseProgress: Float = -1f // -1 = inactif

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!isDocked) {
            startBreatheAnimation()
            startIdleMotion()
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        breatheAnimator?.cancel()
        stopIdleMotion()
        popAnimator?.cancel()
        ringAnimators.forEach { it.cancel() }
        waveAnimators.forEach { it.cancel() }
        maneuverPulseAnimator?.cancel()
    }

    /**
     * À appeler quand une nouvelle instruction de navigation arrive
     * réellement (voir MainActivity.handleNavigationUpdate -- uniquement
     * sur un vrai changement de current_step_index, jamais à chaque tick
     * GPS). Joue un seul anneau qui s'étend et s'estompe, sans boucle --
     * "quelque chose vient de se passer", pas "un état est actif".
     * Fonctionne aussi en mode docked (c'est même son seul rôle là-bas) :
     * indépendante de isDocked, contrairement à la respiration.
     */
    fun pulseManeuver() {
        maneuverPulseAnimator?.cancel()
        maneuverPulseProgress = 0f
        maneuverPulseAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 900
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { anim ->
                maneuverPulseProgress = anim.animatedValue as Float
                invalidate()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    maneuverPulseProgress = -1f
                    invalidate()
                }
            })
            start()
        }
    }

    private fun startBreatheAnimation() {
        breatheAnimator?.cancel()
        breatheAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 3400
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { breathe = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    /** Démarre balancement + queue + clignement (voir la note v6). */
    private fun startIdleMotion() {
        swayAnimator?.cancel()
        swayAnimator = ValueAnimator.ofFloat(-1f, 1f).apply {
            duration = 4600
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { sway = it.animatedValue as Float; invalidate() }
            start()
        }
        tailAnimator?.cancel()
        tailAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2600
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { tailPhase = it.animatedValue as Float; invalidate() }
            start()
        }
        removeCallbacks(blinkRunnable)
        postDelayed(blinkRunnable, 1200L + Random.nextLong(1800L))
    }

    private fun stopIdleMotion() {
        swayAnimator?.cancel()
        tailAnimator?.cancel()
        removeCallbacks(blinkRunnable)
        sway = 0f
        tailPhase = 0f
        isBlinking = false
    }

    /**
     * Animation d'entrée, à appeler une fois quand la vue apparaît à l'écran
     * (voir LoginActivity.onCreate, juste après le bind des vues). Effet
     * "goutte qui atterrit" : la mascotte grossit depuis rien avec un
     * dépassement élastique, et un écrasement/étirement temporaire pendant
     * le rebond simule un impact -- c'est le "signe" demandé pour
     * l'apparition.
     */
    fun playPopIn() {
        popAnimator?.cancel()
        popAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 700
            interpolator = OvershootInterpolator(2.4f)
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                popScale = t.coerceAtLeast(0.0001f)
                val overshoot = (t - 1f).coerceAtLeast(0f)
                popSquashX = 1f + overshoot * 0.9f
                popSquashY = 1f - overshoot * 0.55f
                invalidate()
            }
            start()
        }
    }

    /**
     * Appelé depuis WebSocketAudioService.onSpeakingChanged (via l'Activity).
     * Affiche des ondes sortantes tant que speaking est vrai (voir
     * waveAnimators/waveProgress plus haut) -- le signal visuel dédié à "je
     * suis en train de parler", distinct des anneaux d'écoute. Bascule
     * aussi le bitmap affiché vers mascotSpeaking (voir onDraw).
     */
    fun setSpeaking(speaking: Boolean) {
        if (isSpeaking == speaking) return
        isSpeaking = speaking
        // Parler et écouter ne se chevauchent pas visuellement : les
        // anneaux d'écoute se figent pendant que l'assistant parle. Ne PAS
        // relancer l'écoute automatiquement ici quand speaking repasse à
        // faux -- le bon moment de reprendre dépend du contexte (login vs
        // carte), laissé à l'Activity appelante plutôt que deviné ici.
        if (speaking) setListening(false)

        waveAnimators.forEach { it.cancel() }
        if (speaking) {
            for (i in waveProgress.indices) waveProgress[i] = 0f
            waveAnimators = (0 until 4).map { i ->
                ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 1500
                    startDelay = i * 320L
                    repeatCount = ValueAnimator.INFINITE
                    interpolator = LinearInterpolator()
                    addUpdateListener { anim ->
                        waveProgress[i] = anim.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
            }
        } else {
            waveAnimators = emptyList()
        }
        invalidate()
    }

    /** Appelé depuis WebSocketAudioService.onStateChanged (via l'Activity). */
    fun setConnected(connected: Boolean) {
        if (isConnected == connected) return
        isConnected = connected
        if (!connected) setListening(false)
        invalidate()
    }

    /**
     * Anneaux d'écoute façon Siri. À brancher sur le signal "le micro écoute
     * activement" -- pour l'écran de login, ça correspond à connecté + pas
     * en train de parler (le micro tourne en continu dès la connexion, voir
     * LoginActivity.startAudioCapture()). Pour la carte / confirmation de
     * livraison, aucun signal équivalent n'a encore été identifié avec
     * certitude dans ce codebase -- MainActivity ne l'appelle pas pour
     * l'instant plutôt que de deviner un branchement qui pourrait être faux
     * (voir session_progress_notes.md). Bascule aussi le bitmap affiché vers
     * mascotListening tant que c'est vrai (voir onDraw).
     */
    fun setListening(listening: Boolean) {
        if (isListening == listening) return
        isListening = listening
        ringAnimators.forEach { it.cancel() }
        if (listening) {
            ringProgress[0] = 0f; ringProgress[1] = 0f; ringProgress[2] = 0f
            ringAnimators = (0 until 3).map { i ->
                ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 2200
                    startDelay = i * 550L
                    repeatCount = ValueAnimator.INFINITE
                    interpolator = LinearInterpolator()
                    addUpdateListener { anim ->
                        ringProgress[i] = anim.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
            }
        } else {
            ringAnimators = emptyList()
            invalidate()
        }
    }

    /**
     * Mode "ancré" (carte, pendant la conduite) vs "expressif" (login,
     * confirmation de livraison). En mode ancré : pas de respiration
     * continue -- une image qui bouge en permanence sans lien avec la
     * conduite doit être désactivée au volant (voir la note NHTSA dans
     * session_progress_notes.md) -- juste une lueur douce et fixe. Les
     * anneaux d'écoute et les ondes de parole restent disponibles : un
     * moment ponctuel déclenché par une vraie action, pas un mouvement
     * continu et gratuit.
     */
    fun setDocked(docked: Boolean) {
        if (isDocked == docked) return
        isDocked = docked
        if (docked) {
            breatheAnimator?.cancel()
            breathe = 0f
            stopIdleMotion()
        } else if (isAttachedToWindow) {
            startBreatheAnimation()
            startIdleMotion()
        }
        invalidate()
    }

    /** Formate une valeur 0-255 en deux chiffres hexadécimaux (padded),
     *  pour composer des couleurs ARGB "#AARRGGBB" à la volée (aura). */
    private fun alphaHex(a: Int): String = a.coerceIn(0, 255).toString(16).padStart(2, '0')

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // Respecte une taille explicite si le layout/LayoutParams en donne
        // une (rectangle vertical sur le login pour le corps entier, carré
        // ancré sur la carte) ; wrap_content retombe sur 72dp de côté.
        // Ne force plus un carré (voir la note v5 en tête de fichier) : le
        // contexte docked passe déjà des dimensions égales, donc rien n'y
        // change, mais le login a besoin de largeur != hauteur.
        val defaultPx = dp(72f).toInt()
        val w = resolveSize(defaultPx, widthMeasureSpec)
        val h = resolveSize(defaultPx, heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val size = minOf(w, h)
        val cx = w / 2f
        val cy = h / 2f

        canvas.save()
        canvas.translate(cx, cy)
        canvas.scale(popSquashX * popScale, popSquashY * popScale)

        val baseRadius = size * 0.36f
        val breatheAmt = if (isDocked) 0f else size * 0.012f
        val radius = baseRadius + breatheAmt * breathe

        // Aura -- halo large et doux tout autour de la mascotte, dessiné en
        // tout premier (donc le plus "loin derrière"). Distinct du bloom
        // serré ci-dessous (glowPaint) : plusieurs paliers de transparence
        // sur un rayon nettement plus grand, pour se lire comme un nuage de
        // lumière plutôt qu'un cercle net -- voir la note de version v3.2
        // en tête de fichier pour le détail (notamment le plafond anti-
        // rognage par le parent). Respire légèrement avec le reste de la
        // mascotte et gagne un peu d'intensité pendant l'écoute/la parole ;
        // nettement plus petite et discrète en mode docked (sécurité).
        val canvasHalfSize = size / 2f
        val auraBoost = if (isListening || isSpeaking) 1.12f else 1f
        val auraPulse = if (isDocked) 1f else 0.92f + 0.08f * breathe
        val desiredAuraRadius = (if (isDocked) radius * 1.5f else radius * 2.3f) * auraBoost * auraPulse
        val auraRadius = desiredAuraRadius.coerceAtMost(canvasHalfSize * 0.96f)
        val auraColorHex = if (isConnected) "007377" else "9AA5B1"
        val auraPeakAlpha = if (isDocked) 22 else 46
        auraPaint.shader = RadialGradient(
            0f, 0f, auraRadius,
            intArrayOf(
                "#${alphaHex(auraPeakAlpha)}$auraColorHex".toColorInt(),
                "#${alphaHex(auraPeakAlpha * 55 / 100)}$auraColorHex".toColorInt(),
                "#${alphaHex(auraPeakAlpha * 20 / 100)}$auraColorHex".toColorInt(),
                "#00$auraColorHex".toColorInt()
            ),
            floatArrayOf(0f, 0.4f, 0.72f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawCircle(0f, 0f, auraRadius, auraPaint)

        // Ombre au sol -- ancre visuellement la mascotte plutôt que de la
        // laisser flotter dans le vide. Uniquement en mode docked (visage) :
        // le bitmap du corps entier porte déjà sa propre ombre portée (voir
        // la note v5 en tête de fichier) -- en dessiner une seconde ici la
        // dédoublerait.
        if (isDocked) {
            canvas.drawOval(-radius * 0.7f, radius * 0.78f, radius * 0.7f, radius * 0.95f, shadowPaint)
        }

        // Lueur externe (radiale, transparente vers l'extérieur) -- plus
        // discrète en mode docked pour ne pas attirer l'œil en conduite.
        // Plafonnée comme l'aura ci-dessus (voir la note v3.2 sur le
        // rognage silencieux par le parent).
        val glowRadius = (if (isDocked) radius * 1.35f else radius * 1.9f)
            .coerceAtMost(canvasHalfSize * 0.98f)
        val glowAlphaHex = if (isDocked) "33" else "55"
        glowPaint.shader = RadialGradient(
            0f, 0f, glowRadius,
            intArrayOf("#${glowAlphaHex}007377".toColorInt(), "#00007377".toColorInt()),
            floatArrayOf(0f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawCircle(0f, 0f, glowRadius, glowPaint)

        // Anneaux d'écoute -- dessinés avant le corps pour qu'ils semblent
        // partir de dessous la mascotte. Rayon max plafonné comme l'aura/la
        // lueur ci-dessus (même bug de rognage par le parent, plus visible
        // encore depuis que la boîte du login est passée à 200dp).
        if (isListening) {
            for (i in 0 until 3) {
                val p = ringProgress[i]
                if (p <= 0f) continue
                ringPaint.alpha = ((1f - p) * 160).toInt().coerceIn(0, 255)
                ringPaint.strokeWidth = dp(2f)
                val ringRadius = (radius * (1f + p * 1.3f)).coerceAtMost(canvasHalfSize * 0.98f)
                canvas.drawCircle(0f, 0f, ringRadius, ringPaint)
            }
        }

        // Ondes de parole -- même logique que les anneaux d'écoute, en plus
        // rapproché/rapide et dans la teinte claire pour se lire comme "du
        // son qui sort" plutôt que "du son qui rentre".
        if (isSpeaking) {
            for (i in waveProgress.indices) {
                val p = waveProgress[i]
                if (p <= 0f) continue
                wavePaint.alpha = ((1f - p) * 200).toInt().coerceIn(0, 255)
                wavePaint.strokeWidth = dp(2.2f)
                val waveRadius = (radius * (1f + p * 1.1f)).coerceAtMost(canvasHalfSize * 0.98f)
                canvas.drawCircle(0f, 0f, waveRadius, wavePaint)
            }
        }

        // Pulsation de manoeuvre -- anneau unique, non bouclé, joué quand
        // pulseManeuver() est appelée (voir sa doc plus haut). Rendu comme
        // les anneaux d'écoute/ondes de parole ci-dessus, mais indépendant
        // de isListening/isSpeaking/isDocked : c'est un événement, pas un
        // état. Rayon max plafonné comme le reste (rognage par le parent).
        if (maneuverPulseProgress in 0f..1f) {
            val p = maneuverPulseProgress
            maneuverPulsePaint.alpha = ((1f - p) * 200).toInt().coerceIn(0, 255)
            maneuverPulsePaint.strokeWidth = dp(2.4f)
            val pulseRadius = (radius * (1f + p * 1.5f)).coerceAtMost(canvasHalfSize * 0.98f)
            canvas.drawCircle(0f, 0f, pulseRadius, maneuverPulsePaint)
        }

        // Corps -- bitmap de la mascotte choisi selon l'état ET selon le
        // mode docked/expressif (voir la note v5 en tête de fichier) :
        // visage seul en carré sur la carte (docked), corps entier en
        // "contain-fit" dans toute la vue sur le login (expressif).
        val paint = if (isConnected) mascotPaint else mascotDisconnectedPaint
        if (isDocked) {
            // Visage -- inchangé depuis v4. Léger surdimensionnement (1.12x
            // le diamètre de l'ancien orbe) : les PNG sources ont une marge
            // interne (oreilles/casquette dépassant du cercle de tête) qu'un
            // cadrage pile au diamètre de l'orbe aurait rogné.
            val bitmap = when {
                isSpeaking -> mascotSpeaking
                isListening -> mascotListening
                else -> mascotIdle
            }
            val destHalf = radius * 1.12f
            mascotDestRect.set(-destHalf, -destHalf, destHalf, destHalf)
            canvas.drawBitmap(bitmap, null, mascotDestRect, paint)
        } else {
            // Corps entier -- "contain-fit" dans toute la vue (pas dans le
            // carré de rayon `radius`, qui ne sert ici qu'à l'échelle de
            // l'aura/la lueur/les anneaux) en conservant les proportions
            // réelles du bitmap (pas d'étirement), ancré en bas -- le
            // personnage se tient sur le sol, contrairement à l'ancien orbe
            // centré verticalement. Petites marges (8% en largeur, 6% en
            // bas) pour ne pas coller aux bords de la vue. Depuis la v6,
            // deux calques (queue + reste du corps, voir la note en tête de
            // fichier) plutôt qu'un seul bitmap -- mêmes dimensions
            // intrinsèques pour les deux, donc un seul calcul d'échelle sert
            // aux deux.
            val bodyBitmap = when {
                isSpeaking -> mascotBodySpeaking
                isListening -> mascotBodyListening
                isBlinking -> mascotBodyIdleBlink
                else -> mascotBodyIdle
            }
            val maxW = w * 0.84f
            val maxH = h * 0.94f
            val bw = bodyBitmap.width.toFloat()
            val bh = bodyBitmap.height.toFloat()
            val scale = minOf(maxW / bw, maxH / bh)
            val dw = bw * scale
            val dh = bh * scale
            val left = -dw / 2f
            val bottom = h / 2f - h * 0.03f
            val top = bottom - dh
            mascotDestRect.set(left, top, left + dw, bottom)

            canvas.save()
            // Balancement d'ensemble -- pivot aux pieds (voir la note v6).
            canvas.rotate(sway * 2.5f, 0f, bottom)

            // Queue -- dessinée en premier (comme dans le rig d'origine,
            // elle passe derrière le corps), tourne seule autour de sa base.
            val pivotXDest = left + PIVOT_TAIL_X * scale
            val pivotYDest = top + PIVOT_TAIL_Y * scale
            canvas.save()
            canvas.rotate(sin(tailPhase * (2 * Math.PI)).toFloat() * 9f, pivotXDest, pivotYDest)
            canvas.drawBitmap(mascotBodyTail, null, mascotDestRect, paint)
            canvas.restore()

            canvas.drawBitmap(bodyBitmap, null, mascotDestRect, paint)
            canvas.restore()
        }

        canvas.restore()
    }
}
