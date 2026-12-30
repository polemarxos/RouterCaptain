# RouterCaptain Watch

[Instructions in English](README.md)

Ειδοποιεί το κινητό σου όταν πέφτει το internet στο σπίτι και όταν επανέρχεται. Στο κινητό δεν τρέχει τίποτα γι’ αυτό.

Όταν πέσει η γραμμή, τίποτα μέσα στο σπίτι δεν μπορεί να στείλει μήνυμα. Γι’ αυτό ένα μικρό πρόγραμμα σε server **έξω** από το σπίτι κοιτάζει κάθε λεπτό αν απαντά το router. Μετά από τρεις αποτυχίες στη σειρά στέλνει ειδοποίηση στην εφαρμογή RouterCaptain μέσα από το Firebase της Google.

Ο καθένας βάζει το **δικό του** project στο Firebase. Είναι δωρεάν, και κανείς άλλος δεν μπορεί να σου στείλει μηνύματα ή να δει τα δικά σου.

## Τι χρειάζεσαι
- Την εφαρμογή RouterCaptain, ήδη συνδεδεμένη με τη διεύθυνση MyFRITZ! σου (Ρυθμίσεις → *Από παντού*)
- Έναν Linux server που είναι πάντα ανοιχτός και δεν είναι στο σπίτι σου, με systemd 247 ή νεότερο, Python 3.8 ή νεότερη και openssl. Τα έχουν όλα το Ubuntu 22.04 και το Debian 11 ή νεότερα. Αρκεί ο πιο μικρός server
- Λογαριασμό Google και υπηρεσίες Google Play στο κινητό

Θα κατεβάσεις **δύο αρχεία** από το Firebase. Μην τα μπερδέψεις:

| Αρχείο | Πού μπαίνει | Μυστικό; |
|---|---|---|
| `google-services.json` | στο κινητό | όχι |
| `…-firebase-adminsdk-….json` (ιδιωτικό κλειδί) | στον server | **ναι** |

## 1. Φτιάξε το project στο Firebase
1. Άνοιξε το [console.firebase.google.com](https://console.firebase.google.com) και φτιάξε νέο project, π.χ. `my-home`. Να είναι μόνο γι’ αυτή τη χρήση
2. Το Google Analytics δεν χρειάζεται, κλείσ’ το

## 2. Βάλε το project στην εφαρμογή
1. Μέσα στο project πρόσθεσε εφαρμογή **Android**
2. Όνομα πακέτου (package name), ακριβώς: `com.polemarxos.routercaptain`. Τα άλλα πεδία μένουν κενά
3. Κατέβασε το `google-services.json`. Τα υπόλοιπα βήματα εκεί είναι για προγραμματιστές, προσπέρασέ τα
4. Βάλε το αρχείο στο κινητό σου
5. RouterCaptain → Ρυθμίσεις → *Ειδοποίηση όταν πέφτει το internet* → **Επιλογή αρχείου**. Πρέπει να γράψει ότι συνδέθηκε με το project σου. Όταν ρωτήσει, επίτρεψε τις ειδοποιήσεις

## 3. Πάρε το κλειδί για τον server
1. Στο Firebase: γρανάζι → **Project settings** → **Service accounts** → **Generate new private key** → **Generate key**. Κατεβαίνει ένα αρχείο
2. Αντίγραψέ το στον server σου, π.χ. από τον υπολογιστή:
```
scp my-home-firebase-adminsdk-abc.json user@my-server:key.json
```
Όποιος έχει αυτό το αρχείο μπορεί να στέλνει ειδοποιήσεις μέσα από το project σου. Μην το βάλεις ποτέ στο GitHub, σε συνομιλία ή στο κινητό.

## 4. Εγκατάσταση στον server
Στην εφαρμογή πάτα **Αντιγραφή εντολής**, κάνε επικόλληση στο τερματικό του server και τρέξ’ τη. Μοιάζει έτσι:
```
curl -fsSLo rcw.py https://raw.githubusercontent.com/polemarxos/RouterCaptain/main/server/routercaptain-watch.py && sudo python3 rcw.py install --address abc.myfritz.net:49317 --topic rc-… --project my-home --lang el
```
Τρέξ’ τη στον φάκελο όπου είναι το κλειδί και το βρίσκει μόνη της. Αλλιώς το ζητάει, ή πρόσθεσε στο τέλος της εντολής `--key φάκελος/key.json`.

Μετά στείλε μια δοκιμή και σβήσε το αντίγραφο του κλειδιού. Το πρόγραμμα έχει κρατήσει το δικό του:
```
sudo routercaptain-watch test
rm key.json rcw.py
```

## Εντολές
```
sudo routercaptain-watch status    # τι βλέπει τώρα
sudo routercaptain-watch test      # στέλνει δοκιμαστική ειδοποίηση
sudo routercaptain-watch install   # αλλαγή ρύθμισης: --address, --lang, --key
sudo routercaptain-watch update    # παίρνει τη νέα έκδοση, κρατά τις ρυθμίσεις
sudo routercaptain-watch remove    # τα σβήνει όλα, και το κλειδί
journalctl -u routercaptain-watch  # το αρχείο καταγραφής
```
Δεν ενημερώνεται μόνο του, παρά μόνο όταν τρέξεις `update`. Αν η νέα έκδοση δεν ξεκινήσει, επανέρχεται η παλιά.

## Αν κάτι δεν δουλεύει
| Τι βλέπεις | Τι κάνεις |
|---|---|
| *Your router does not answer from here* | Έλεγξε διεύθυνση και θύρα, και ότι στο FRITZ!Box είναι ανοιχτή η πρόσβαση από το internet με HTTPS. Αν το σπίτι έχει μόνο IPv6, χρειάζεται IPv6 και ο server |
| *Both must be the same* | Το κλειδί και το `google-services.json` είναι από δύο διαφορετικά projects. Κατέβασέ τα από το ίδιο |
| *Google answered 403* | Project settings → Cloud Messaging: πρέπει να είναι ενεργό το *Firebase Cloud Messaging API (V1)* |
| *Google answered 400* ή *401* | Το κλειδί σβήστηκε στο Firebase ή η ώρα του server είναι λάθος (`timedatectl`). Βγάλε νέο κλειδί και τρέξε `install --key key.json` |
| Η Google πήρε το μήνυμα αλλά δεν έρχεται τίποτα | Επίτρεψε τις ειδοποιήσεις της εφαρμογής. Ένα νέο κανάλι μπορεί να θέλει λίγα λεπτά, οπότε ξαναδοκίμασε. Δες ότι η εντολή είναι από αυτό το κινητό |
| Η εφαρμογή λέει ότι το αρχείο είναι για άλλη εφαρμογή | Το όνομα πακέτου στο Firebase δεν είναι `com.polemarxos.routercaptain` |

## Καλό να ξέρεις
- **Δεν κάνει ποτέ σύνδεση με λογαριασμό στο router.** Ανοίγει μια σύνδεση, βλέπει ότι κάτι απαντά και την κλείνει. Δεν ξέρει τον κωδικό σου
- Διεύθυνση, κανάλι και κλειδί είναι στα `/etc/routercaptain-watch.conf` και `/etc/routercaptain-watch-firebase.json`. Τα διαβάζει μόνο ο root και δεν γράφονται ποτέ στο αρχείο καταγραφής
- Η ειδοποίηση περνά από την Google και λέει μόνο ότι έπεσε ή επανήλθε το internet και για πόση ώρα. Η διεύθυνσή σου δεν στέλνεται
- Αν ο ίδιος ο server δεν έχει internet, δεν βγάζει συμπέρασμα για το σπίτι και στέλνει αργότερα ό,τι έχασε
- Δεν ξεχωρίζει αν έπεσε η γραμμή, κόπηκε το ρεύμα ή κόλλησε το router
- Αν είσαι στο Wi-Fi του σπιτιού, η ειδοποίηση έρχεται μόλις το κινητό γυρίσει σε δεδομένα
- Αν διαρρεύσει το κλειδί, σβήσ’ το στο Google Cloud console, στα *Service accounts*, και βγάλε νέο

## Δοκιμές
```
python3 -m unittest server/test_watch.py
```
