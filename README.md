# RouteMate — Application Android du livreur

Application Android (Kotlin) pour chauffeurs-livreurs : le livreur parle à un
**assistant vocal** (connexion, questions sur ses livraisons, prise de
notes, contrôle de l'app) pendant que l'app le guide en **navigation
turn-by-turn** vers chaque livraison. Les deux côtés sont servis par deux
serveurs séparés (voir les dépôts `skill-based-agent-test` et
`navigation-backend`), retrouvés automatiquement sur le réseau local.

C'est la version "RouteMate" du projet (installable à côté de l'ancienne
`FrontNavigationApp` sur le même téléphone, sous un autre nom/icône). Il
existe donc actuellement deux versions de l'app sur le même téléphone :
`FrontNavigationApp`, avec son design sombre d'origine, et **RouteMate**,
avec la nouvelle identité crème/teal/corail décrite ci-dessous — ce README
ne concerne que RouteMate.

## Nouveautés

- **Nouvelle identité RouteMate** : palette crème/teal/corail reprise des
  couleurs de la mascotte (l'ancien thème sombre "cockpit" documenté dans
  `DESIGN.md` est abandonné, ce fichier est obsolète sur ce point), mascotte
  illustrée façon chat/renard livreur avec plusieurs états (repos,
  clignement, écoute, parole) au lieu de l'ancien orbe abstrait.
- **Prise de notes vocale sur une livraison** : le livreur peut dire par
  exemple *"note that the client wasn't there"* pendant qu'il navigue vers
  une livraison, puis se faire relire ses notes avec *"what are my notes on
  this delivery?"*. Les notes s'accumulent (plusieurs notes possibles pour
  la même livraison) et sont automatiquement rattachées à la livraison en
  cours de route.
- **Correctif "montre-moi la carte" / "recentre"** : la commande ne
  fonctionnait plus dès qu'un autre écran (liste des livraisons, guidage
  détaillé) recouvrait la carte — corrigé, la carte revient bien au premier
  plan maintenant.
- **Icône de manœuvre corrigée** : l'icône affichée à l'écran correspondait
  rarement à la bonne direction (la plupart des virages affichaient une
  flèche tout droit même quand l'instruction parlée était correcte) —
  corrigé côté calcul d'itinéraire.
- **Réponses vocales plus propres et plus fiables** : suppression du
  markdown que le modèle ajoutait parfois dans ses réponses parlées (des
  `**` lus ou visibles dans les logs), message de bienvenue après connexion
  qui annonce maintenant le nom du livreur et une estimation de durée de
  tournée, et plusieurs correctifs de robustesse côté serveur vocal
  (délais d'attente sur les appels au modèle, historique de conversation
  qui ne grossit plus indéfiniment) pour des réponses plus rapides et qui
  ne restent plus bloquées.
- **Mode de test sans compte livreur réel** : un interrupteur côté serveur
  vocal permet de tester toute l'app (connexion, livraisons, navigation,
  notes) avec un livreur et un planning fictifs plutôt qu'un vrai compte
  Akkurad — voir la section Tester ci-dessous.

## Ce dont vous avez besoin

- Un **ordinateur Windows** avec le projet ouvert (ce dossier), et Android
  Studio installé.
- Un **téléphone Android** (Android 7.0 / API 24 ou plus récent).
- **Les deux serveurs démarrés sur l'ordinateur et sur le même réseau WiFi
  que le téléphone** : `skill-based-agent-test` (assistant vocal, port
  8001) et `navigation-backend` (navigation, port 8000). L'app les retrouve
  toute seule sur le réseau local (mDNS), pas besoin de renseigner
  d'adresse IP à la main.
- Une connexion internet **sur le téléphone** (fond de carte +
  authentification).

Les quatre étapes ci-dessous préparent l'ordinateur et le téléphone, une
seule fois. Ensuite, réinstaller l'app à chaque nouvelle version ne prend
que l'étape 4.

## Étape 1 — Préparer l'ordinateur (Java)

Compiler l'app demande un JDK 17 ou plus récent. Le plus simple est
d'utiliser celui déjà fourni avec Android Studio, sans en installer un
séparément.

Ouvrir PowerShell dans le dossier du projet et taper :

```powershell
java -version
```

- Si une version 17 ou plus s'affiche, c'est bon, passer à l'étape 2.
- Sinon (message d'erreur ou version trop ancienne), indiquer à PowerShell
  où se trouve le Java fourni par Android Studio :

```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
java -version   # doit maintenant afficher une version 17 ou plus
```

Cette commande ne vaut que pour la fenêtre PowerShell ouverte : à refaire à
chaque nouvelle fenêtre. Pour l'avoir en permanence, chercher "Variables
d'environnement" dans le menu Démarrer → *Modifier les variables
d'environnement système* → bouton *Variables d'environnement...* → dans
*Variables système*, créer une variable `JAVA_HOME` avec la valeur
`C:\Program Files\Android\Android Studio\jbr`, puis modifier la variable
`Path` pour y ajouter `%JAVA_HOME%\bin`. Fermer et rouvrir PowerShell pour
que ça prenne effet.

## Étape 2 — Préparer le téléphone Android

### 2.1 Activer les options développeur

1. Sur le téléphone : **Paramètres → À propos du téléphone**.
2. Chercher **Numéro de build** (ou *Build number*) et taper dessus
   **7 fois de suite**. Un message confirme que le mode développeur est
   activé.
3. Retourner dans **Paramètres**, une nouvelle entrée **Options pour les
   développeurs** est maintenant visible (souvent sous *Système*).

### 2.2 Connecter le téléphone à l'ordinateur (adb)

`adb` est l'outil qui permet à l'ordinateur de parler au téléphone pour y
installer l'app. Il est déjà installé avec Android Studio, mais pas
forcément accessible depuis PowerShell. Dans PowerShell :

```powershell
$env:Path = "$env:LOCALAPPDATA\Android\Sdk\platform-tools;$env:Path"
adb version   # doit afficher un numéro de version, pas une erreur
```

(Même remarque que pour Java : à refaire à chaque nouvelle fenêtre
PowerShell, sauf à l'ajouter à la variable `Path` de façon permanente comme
à l'étape 1.)

Ensuite, deux façons de connecter le téléphone — le câble USB est le plus
simple et le plus fiable pour débuter :

**Option A — par câble USB**

1. Dans **Options pour les développeurs**, activer **Débogage USB**.
2. Brancher le téléphone à l'ordinateur avec un câble USB.
3. Une fenêtre apparaît sur le téléphone : *Autoriser le débogage USB ?* →
   cocher *Toujours autoriser depuis cet ordinateur* puis **Autoriser**.
4. Vérifier depuis PowerShell :

```powershell
adb devices
```

Le téléphone doit apparaître avec le mot `device` à côté (pas
`unauthorized` — si c'est le cas, regarder l'écran du téléphone et accepter
la fenêtre d'autorisation).

**Option B — sans fil (débogage WiFi, Android 11+, sans câble)**

1. Dans **Options pour les développeurs**, activer **Débogage sans fil**.
2. Toucher **Débogage sans fil** pour entrer dans l'écran, puis **Coupler
   l'appareil avec un code de couplage**. Une adresse IP, un port, et un
   code à 6 chiffres s'affichent.
3. Dans PowerShell (remplacer par les valeurs affichées sur le téléphone) :

```powershell
adb pair <adresse-ip>:<port-de-couplage>
```

PowerShell demande le code à 6 chiffres : le taper puis Entrée.

4. Une fois couplé, revenir à l'écran principal **Débogage sans fil** du
   téléphone : il affiche une **autre** adresse IP et un **autre** port
   (le port de connexion, différent de celui du couplage). S'y connecter :

```powershell
adb connect <adresse-ip>:<port-de-connexion>
adb devices   # le téléphone doit apparaître avec l'état "device"
```

Téléphone et ordinateur doivent être sur le **même réseau WiFi** pour cette
option.

## Étape 3 — Démarrer les deux serveurs

Avant de lancer l'app, démarrer, sur l'ordinateur (voir le README de
chaque dépôt pour le détail) :

- le serveur vocal (`skill-based-agent-test`, port 8001)
- le serveur de navigation (`navigation-backend`, port 8000)

L'app les retrouve automatiquement dès qu'ils tournent sur le même réseau
WiFi que le téléphone.

## Étape 4 — Compiler et installer l'app

**Avec Android Studio (recommandé) :** ouvrir ce dossier dans Android
Studio, laisser Gradle se synchroniser, puis cliquer sur Run ▶ avec le
téléphone sélectionné comme appareil.

**En ligne de commande :**

```powershell
adb devices                          # vérifier que le téléphone apparaît en "device"
.\gradlew.bat installDebug           # compile et installe l'app sur le téléphone
adb shell monkey -p com.example.osm_map.routemate -c android.intent.category.LAUNCHER 1   # lance RouteMate
```

Au premier lancement, accepter les autorisations demandées sur le téléphone
(micro, caméra, position) — sans elles, l'assistant vocal et la navigation
ne peuvent pas fonctionner.

## Tester : scénarios

Ces scénarios couvrent ce qui est fonctionnel aujourd'hui et donnent le
périmètre du travail à valider. Les commandes vocales se disent **en
anglais** (le micro/la synthèse vocale ne comprennent que l'anglais, même
si tout le reste — écrans, ce README — est en français).

**Scénario 1 — Connexion**
Lancer l'app (serveurs déjà démarrés). À l'écran de connexion, dire un
numéro de série à voix haute (des chiffres en anglais, ex. *"zero zero zero
zero zero zero"*). Pour tester sans compte Akkurad réel, activer
`USE_FAKE_TRIPS_FOR_TESTING` dans
`AGENT/services/core/skills/Delivery_info_manager.py` côté
`skill-based-agent-test` : n'importe quel numéro fonctionne alors, et un
planning fictif de 5 livraisons se charge automatiquement.
→ Attendu : confirmation vocale de connexion, message de bienvenue avec le
prénom du livreur et une estimation de la durée de la tournée, puis
affichage de la carte.

**Scénario 2 — Questions sur les livraisons**
Dire par exemple *"where is my next delivery?"*, *"how many deliveries do I
have left?"*, *"what is the status of Sarah's delivery?"*, *"am I almost
done with my deliveries?"*.
→ Attendu : réponse vocale cohérente avec le planning chargé.

**Scénario 3 — Navigation et affichage à l'écran, tout à la voix**
- *"start the navigation"* → un itinéraire se trace vers la première
  livraison planifiée, avec bandeau de manœuvre et estimation d'arrivée.
- *"show me the turn by turn directions"* (ou *"give me the full list of
  instructions"*) → la liste complète des instructions de guidage
  virage par virage s'affiche à l'écran.
- *"show me the delivery list"* → la liste des livraisons du jour s'affiche.
- *"recenter"* (ou *"show me the map"*) → l'app revient sur la carte, même
  si un autre écran la recouvrait.
- *"how much longer until I arrive?"* → estimation du temps/distance restant.
- *"stop the navigation"* → arrêt de la navigation.
→ Attendu : chaque phrase déclenche la bonne action à l'écran, sans jamais
toucher le téléphone.

**Scénario 4 — Notes vocales sur une livraison en cours**
Pendant une navigation en cours (scénario 3), dire par exemple *"add a note
that the gate code is 1234"*, puis plus tard *"note that there's a dog in
the yard"*. Ensuite demander *"what are the notes for this delivery?"*.
→ Attendu : l'assistant relit fidèlement les deux notes, dans l'ordre,
pour la livraison en cours.

**Scénario 5 — Arrivée et preuve de livraison**
Continuer la navigation jusqu'à l'arrivée sur les lieux (pour tester sans
conduire, voir le script de simulation de trajet mentionné dans le README
de `navigation-backend`).
→ Attendu : un dialogue de confirmation d'arrivée apparaît, suivi d'une
prise de photo comme preuve de livraison, puis passage automatique à la
livraison suivante.

**Scénario 6 — Redémarrage de l'app**
Fermer complètement l'app puis la rouvrir, se reconnecter.
→ Attendu : le planning et les statuts des livraisons déjà traitées sont
conservés.

## Hors scope — à ne pas tester pour l'instant

- **Compte livreur réel (Akkurad)** : sauf si vous avez de vrais
  identifiants, restez sur le mode de test (`USE_FAKE_TRIPS_FOR_TESTING`).
- **Réorganiser ou supprimer manuellement une livraison de la tournée** :
  cet écran a été retiré du projet.
- **Appeler le client** : fonctionnalité pas encore développée.
- **Mode sombre / nuit** : pas encore implémenté, ne pas juger le rendu
  visuel de nuit.
- **Performance et temps de réponse comme référence finale** : les tests se
  font sur PC + téléphone, pas sur le matériel embarqué final visé par le
  projet (Jetson Orin + Odroid) — des réponses un peu lentes sur ce setup
  ne présument pas de la performance finale.

## En cas de problème

- `adb` ou `java` "n'est pas reconnu" : la commande `$env:Path = ...` de
  l'étape 1 ou 2 n'a pas été (re)lancée dans cette fenêtre PowerShell.
- `adb devices` affiche `unauthorized` : regarder l'écran du téléphone et
  accepter la fenêtre d'autorisation du débogage.
- `adb devices` n'affiche rien : câble USB mal branché, débogage USB/sans
  fil désactivé, ou téléphone et PC pas sur le même réseau WiFi (mode sans
  fil).
- L'app ne trouve pas les serveurs : vérifier que les deux serveurs
  tournent bien et que le téléphone est sur le **même réseau WiFi** que
  l'ordinateur.

Le format des messages échangés avec le serveur de navigation est détaillé
dans `PROTOCOL.md`.
