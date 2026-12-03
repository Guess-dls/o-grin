# Ogrin2

/skill:migrate-external-project Source: code archive. Migrate the attached project into Lovable.

This project was built with [Lovable](https://lovable.dev).

**Live app**: https://ogrin2.lovable.app

## Build with Lovable

Continue developing this project in the [Lovable editor](https://lovable.dev/projects/ec031696-8e2d-4ac8-b365-14e0c3dba287).

- **Ship faster**: describe what you want to build and Lovable handles the code.
- **Stay in sync**: every change made in Lovable is committed straight to this repository.
- **Full ownership**: this code is yours. Push to `main` on GitHub and your changes sync back into Lovable, ready for your next prompt.

## Lien de validation des inscriptions

Les e-mails de confirmation renvoient par défaut vers `https://ogrin.mity.rest/`.
Pour choisir une autre adresse, définir la variable publique `VITE_SIGNUP_REDIRECT_URL`.
Ajouter également cette adresse, terminée par `/**`, dans **More → Users → Auth settings → Advanced → Redirect URLs**.

## Development

Prefer working locally? You need Node.js and npm — [install with nvm](https://github.com/nvm-sh/nvm#installing-and-updating).

```sh
git clone <this-repository-url>
cd <repository-name>
npm i
npm run dev
```

## Badges numériques PWA

Le compteur est calculé à partir des messages existants : reçus, non lus, non masqués, non supprimés, non expirés et hors messages système. Une version par compte évite qu’un ancien Push rétablisse un badge erroné. Les lectures, suppressions et le bouton **Marquer comme non lu** synchronisent les sessions.

- **Application ouverte :** mise à jour par événement privé en temps réel ; les échecs réseau ne remplacent pas le dernier total confirmé par zéro.
- **Application fermée :** le traitement Push sécurisé existant regroupe le dernier total par appareil chaque minute, avec le délai supplémentaire éventuellement imposé par le système. Chaque appareil doit avoir activé les notifications. Les appareils déjà abonnés récupèrent le nouveau worker à leur prochaine ouverture.
- **iPhone/iPad :** iOS/iPadOS 16.4 minimum, application ajoutée à l’écran d’accueil, ouverte depuis son icône, et notifications/pastilles autorisées dans les réglages système.
- **Android :** Chrome ne prend pas en charge le contrôle numérique de l’icône par la Badging API ; le lanceur affiche une pastille ou un compteur à partir des notifications. Ce compteur n’est pas garanti égal au nombre de messages. Le total exact et « 99+ » restent dans l’application.
- **Windows/macOS :** badge natif des applications installées depuis les navigateurs compatibles Chrome/Edge. Les autres navigateurs/systèmes conservent les compteurs dans Discussions et la navigation.
- **« 99+ » :** la Badging API reçoit le total exact ; elle accepte un nombre et non ce texte. Seul le système choisit le rendu du badge natif.
- **Contraintes Push :** une PWA ne dispose pas de Push silencieux garanti. Le worker utilise un seul résumé remplaçable ; une synchronisation application fermée peut donc afficher une notification silencieuse, y compris « Tous vos messages ont été lus ». « Ne pas déranger » suspend les envois ; le compteur se resynchronise à la réouverture. Les discussions muettes ne produisent pas de son/vibration du résumé, mais leur total reste compté.
- **Confidentialité :** le worker ne conserve que l’identifiant lié à l’appareil, la version et le dernier total ; aucun jeton ni contenu de message. La déconnexion efface la liaison, les alertes et le badge, et désabonne l’appareil.
- **Son/vibration :** le système garde le dernier mot ; une notification Web silencieuse ne peut pas demander une vibration en même temps. La préférence sans son est prioritaire pour éviter un refus de notification.

Références : [Badging API et Android](https://developer.chrome.com/docs/capabilities/web-apis/badging-api), [Badges iOS](https://webkit.org/blog/14112/badging-for-home-screen-web-apps/).

### Vérifications

Tests automatisés du worker : total exact au-delà de 99, arrière-plan/fermeture, regroupement, lectures, suppression du badge à zéro, doublons et versions anciennes, redémarrage du worker, changement de compte et déconnexion.

Parcours connecté vérifié entre deux comptes temporaires : réception de deux messages envoyés dans l’interface, suppression d’un non-lu, lecture de tous, marquage non lu dans l’interface, lecture depuis une seconde session, déconnexion/reconnexion et réglages à 431 px. Les appels Badging ont été instrumentés dans le navigateur de test : cela vérifie les valeurs transmises, pas l’apparence d’une icône système.

**À vérifier après publication sur des appareils physiques :** installation Android/iOS, réception Push réelle en arrière-plan et application fermée, rendu du badge natif, autorisations de pastilles et restrictions d’économie d’énergie. Le navigateur automatisé ne peut pas confirmer ces comportements système ; aucun résultat de test physique n’est revendiqué.
