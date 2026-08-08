# Only Navigation App — Navigation de livraisons (Android)

Application Android (Kotlin) pour chauffeurs-livreurs : gestion locale d'un **planning de
livraisons** et **navigation turn-by-turn** vers chaque livraison. Cette version est
**100 % autonome** (aucun serveur requis) : elle est issue de la transformation de
l'ancienne application à assistant vocal — le vocal/serveur a été retiré, le **moteur de
navigation d'origine est conservé tel quel** et piloté par une interface locale simple.

| Document | Contenu |
|---|---|
| `README.md` (ce fichier) | Compiler, exécuter, tester + travail convenu |
| `CLAUDE.md` | Documentation complète de l'application (architecture, décisions) |
| `PROTOCOL.md` | **Référence pour le serveur de navigation** : scénarios d'intégration, formats d'échange |

## Fonctionnalités

- Carte MapLibre plein écran centrée sur la position GPS (GPS téléphone en fallback
  automatique du modem SIM7600 embarqué ; aucun root nécessaire pour tester)
- Menu bas : **Add delivery** (formulaire + position choisie en touchant la carte),
  **Order deliveries** (réordonnancement drag & drop, suppression par glisser latéral),
  **Start navigation**, **Stop navigation** (pause/reprise), **Plannings** (historique,
  rechargement, suppression)
- Cycle automatique : itinéraire OpenRouteService → guidage turn-by-turn (widget :
  manœuvre, distance, rue, ETA) → recalcul hors-route (>30 m) → à l'arrivée (<50 m)
  dialogue « Réussie / Échouée » → livraison suivante → dialogue « Fin du planning »
- Statuts : `planified` → `succeeded` | `failed` ; persistance locale JSON
  (les plannings survivent au redémarrage)

## 1. Compiler

### Prérequis

- **Android Studio** (Flamingo ou +) — ou à défaut un JDK 17+ et le SDK Android (API 36)
- Un **téléphone Android** (API 24 minimum) avec le **débogage USB activé**
  (Paramètres → À propos → taper 7 fois sur « Numéro de build » → Options développeur
  → Débogage USB)
- Une connexion internet **sur le téléphone** (itinéraires OpenRouteService + fond de carte)

### Compilation en ligne de commande

Windows (PowerShell) :
```powershell
git clone https://github.com/solairkopp-cell/only-navigation-app.git
cd only-navigation-app
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'   # JDK embarqué d'Android Studio
.\gradlew.bat assembleDebug          # compile → app/build/outputs/apk/debug/app-debug.apk
```

Linux / macOS :
```bash
git clone https://github.com/solairkopp-cell/only-navigation-app.git
cd only-navigation-app
export JAVA_HOME=/opt/android-studio/jbr    # ou tout JDK 17+
./gradlew assembleDebug
```

Si le SDK n'est pas trouvé : créer `local.properties` à la racine avec
`sdk.dir=<chemin du SDK Android>` (Android Studio le fait automatiquement à l'ouverture
du projet).

Sous Android Studio : ouvrir le dossier du projet, laisser la synchronisation Gradle se
terminer, puis Run ▶ sur l'appareil connecté.

## 2. Exécuter

```powershell
adb devices                          # vérifier que le téléphone est listé "device"
.\gradlew.bat installDebug           # compile + installe sur l'appareil connecté
adb shell monkey -p com.example.osm_map -c android.intent.category.LAUNCHER 1   # lancer
```

Au premier lancement, **accepter la permission de localisation** (« Lorsque l'app est
utilisée »). La carte doit se centrer sur votre position (point bleu) en quelques secondes
— près d'une fenêtre ou en extérieur si le fix tarde (les positions de précision >40 m
sont volontairement ignorées).

Logs utiles pendant les tests :
```powershell
adb logcat -s NAV:D NAV_END:D MAIN:D LocationProvider:D ORS:E AndroidRuntime:E
```
(`NAV` = guidage pas-à-pas, `LocationProvider` = source GPS, `ORS:E` = erreurs de calcul
d'itinéraire.)

## 3. Tester (scénario complet pas à pas)

Astuce de test sans se déplacer : placer une livraison **à moins de 50 m de sa position**
fait apparaître immédiatement le dialogue d'arrivée — parfait pour valider le cycle
complet depuis un bureau.

1. **Créer un planning** : rien à faire, un planning courant existe toujours.
   Menu `Plannings` → « ➕ Nouveau planning » pour repartir de zéro.
2. **Ajouter des livraisons** : `Add delivery` → remplir le formulaire (nom du colis
   obligatoire) → « Choisir la position sur la carte » → toucher la carte → « Ajouter ».
   Répéter pour 2-3 livraisons (mélanger : une proche <50 m, d'autres à quelques km).
3. **Ordonner** : `Order deliveries` → maintenir une ligne et glisser verticalement pour
   réordonner ; glisser latéralement pour supprimer (confirmation).
4. **Naviguer** : `Start navigation` → l'itinéraire bleu se trace vers la 1ʳᵉ livraison
   `planified`, le widget turn-by-turn s'affiche (manœuvre, distance, rue, ETA).
   En se déplaçant : la partie parcourue devient grise, les instructions avancent ;
   s'écarter de >30 m du tracé déclenche un recalcul automatique.
5. **Arrivée** : à <50 m de la destination, dialogue « Livraison réussie / échouée » →
   répondre → navigation automatique vers la suivante → après la dernière,
   dialogue « Fin du planning ».
6. **Pause/reprise** : `Stop navigation` (guidage masqué, planning conservé) puis
   `Start navigation` (reprise vers la livraison en cours, recalcul depuis la position
   actuelle).
7. **Persistance** : fermer complètement l'app, la rouvrir → planning et statuts intacts.
   `Plannings` → recharger un planning déjà essayé → tous les statuts reviennent à
   `planified` (re-testable à volonté).

**Grille de rapport de test T1-T11** : voir `PROTOCOL.md` section 2 — chaque point à
noter OK/KO + commentaire.

Note : la clé API OpenRouteService est dans `app/src/main/java/com/example/osm_map/map/Constants.kt`
(quota gratuit ~40 requêtes/min). En cas d'erreurs `ORS` dans les logs, en créer une sur
openrouteservice.org.

## 4. Travail à faire (démarche convenue)

Dans l'ordre, pour le membre en charge du **serveur de navigation** (FastAPI/Python,
cible Jetson Nano Super, OSRM/OSM, agent conversationnel) :

1. **Tester cette application** sur téléphone et produire un **rapport de test**
   (grille T1-T11 de `PROTOCOL.md` §2) : fonctionne bien / défaillances constatées.
2. **Étudier puis essayer les deux scénarios d'intégration** (spécifiés dans `PROTOCOL.md`) :
   - **Scénario 1** (`PROTOCOL.md` §5) : garder le serveur intact, adapter l'app —
     l'app devient un écran de carte mis à jour par le serveur (guidage côté serveur).
   - **Scénario 2** (`PROTOCOL.md` §4) : garder l'app intacte, adapter le serveur —
     le serveur reçoit l'état de navigation émis par l'app (`nav_status`, 1 Hz) qui
     alimente l'agent conversationnel (« temps restant ? distance restante ? »), et
     expose le calcul d'itinéraire au format compatible ORS (plug-compatible, zéro
     modification du moteur de l'app).
3. **Retenir le scénario le plus fiable** au vu des essais.
4. Plus tard, lors du développement de l'application centralisée **Planning Routing**
   (dispatcheur, plannings multi-livreurs, OSRM/OSM) : réévaluer l'intérêt de déplacer
   une partie du moteur de navigation au niveau central (`PROTOCOL.md` §6 — le message
   `trips_list` déjà supporté par l'app est prévu pour la distribution des plannings).

**Contrainte à respecter** : le moteur de navigation de l'app
(`map/NavigationService.kt`, `map/MapLibreService.kt`, `map/OpenRouteService*.kt`,
`ui/NavigationWidget.kt`, `gps/GpsManager.kt`) est réutilisé **tel quel** — toute
évolution passe par l'orchestration ou des wrappers (voir `CLAUDE.md`).

L'implémentation WebSocket complète d'origine (transport, reconnexion, routage JSON),
réutilisable pour les deux scénarios, est consultable au commit **`dc8d2e1`**.
