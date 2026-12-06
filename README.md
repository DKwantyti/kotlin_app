# UniMessenger


Prosty komunikator uczelniany: grupy, czat z prowadzącym, historia wiadomości na serwerze oraz pliki i zdjęcia do 1 GB.

To wersja demonstracyjna pod projekt studencki.

Projekt jest po angielsku (kod, interfejs, komunikaty API). 

## Części

- `app` — aplikacja Android, architektura MVVM
- `server` — mikroserwis REST (Ktor)
- `domain` — wspólne reguły: hasło, pliki, role

W wymaganiach jest zapis „MVVC”. Tu jest MVVM: ekran (View), ViewModel i repozytorium, które woła API.

## Przygotowanie i uruchomienie

Użyj JDK 17 lub nowszego i wrappera Gradle z repozytorium. Do uruchomienia bazy potrzebny jest Docker Compose lub lokalny PostgreSQL 16. Do zbudowania aplikacji zainstaluj w Android Studio platformę Android API 37 i skonfiguruj `ANDROID_HOME` lub `sdk.dir` w lokalnym pliku `local.properties`.

Polecenia poniżej używają powłoki Bash. W PowerShell zamień `./gradlew` na `.\gradlew.bat`, a `export NAZWA=wartość` na `$env:NAZWA = 'wartość'`.

```bash
docker compose up -d postgres
./gradlew -PincludeAndroid=false :server:run
```

Compose tworzy lokalną bazę `unimessenger` z kontem demonstracyjnym bazy `postgres` i hasłem `postgres`. Serwer inicjalizuje i aktualizuje schemat z `server/src/main/resources/schema.sql` przy starcie. Jeżeli korzystasz z własnej instancji PostgreSQL, utwórz bazę i ustaw dane połączenia przed uruchomieniem serwera.

```bash
export DB_URL=jdbc:postgresql://localhost:5432/unimessenger
export DB_USER=postgres
export DB_PASSWORD=postgres # tylko dla lokalnej bazy z Compose
export PORT=8080
export UPLOAD_DIR=uploads
curl -fsS http://localhost:8080/health
```

`GET /health` zwraca `{"status":"ok"}`. Dla instalacji poza lokalnym komputerem ustaw własne dane bazy i losowy `JWT_SECRET` w środowisku serwera.

Na potrzeby lokalnego demo ustaw `ENABLE_DEMO_TEACHER=true`, aby włączyć konto demonstracyjne. Domyślnie serwer nie tworzy tego konta i odrzuca logowanie na wcześniej utworzone konto demonstracyjne.

- email: `teacher@uni.local`
- hasło: `Teacher12345`

Student zakłada konto sam: email i własne hasło (minimum 8 znaków, litera i cyfra).

## Rejestracja wykładowcy

Po sprawdzeniu statusu wykładowcy pracownik dziekanatu z dostępem do środowiska serwera wydaje kod dla jego adresu e-mail i jednostki. Polecenie korzysta z tych samych ustawień bazy co serwer. W środowisku uczelni ustaw własny `JWT_SECRET`.

```bash
./gradlew -q :server:run --args='issue-teacher-code anna@uni.local "Computer science"'
```

Przekaż wykładowcy wyświetlony kod prywatnym kanałem. Kod ma sześć cyfr (może zaczynać się od zera), jest ważny przez 24 godziny i blokuje się po pięciu błędnych próbach. Ponowne wydanie zastępuje poprzedni kod. Rejestracja wykorzystuje kod tylko raz i przypisuje jednostkę podaną przez dziekanat.

W aplikacji wybierz „Rejestruję się jako wykładowca”, przejdź do potwierdzenia i wpisz kod przypisany do adresu e-mail z formularza.

## Aplikacja Android

Otwórz folder projektu w Android Studio i uruchom moduł `app` albo zbuduj i zainstaluj APK na uruchomionym emulatorze.

```bash
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.university.messenger/.ui.login.LoginActivity
```

Adres serwera na ekranie logowania:

- emulator: `http://10.0.2.2:8080`
- telefon w tej samej sieci: `http://IP-komputera:8080`

Ekrany obejmują logowanie, rejestrację studenta i wykładowcy, listę kanałów, profil i czat. Z listy kanałów otwórz „Mój profil”, aby zmienić nazwę wyświetlaną. Rola, e-mail i jednostka pozostają danymi konta.

## Rozmowy i grupy

Dotknij wiadomości, aby otworzyć menu odpowiedzi, reakcji i kopiowania. Własne wiadomości można też edytować, ukrywać lub usuwać trwale. Menu paska rozmowy umożliwia wyszukiwanie w treści wiadomości i nazwach załączników. Właściciel grupy może z tego menu dodać uczestnika po adresie e-mail istniejącego konta.

## E-mail przez Gmail

Na serwerze ustaw wszystkie zmienne środowiskowe:

- `GMAIL_ADDRESS` — adres Gmail, z którego będą wysyłane wiadomości.
- `GMAIL_APP_PASSWORD` — hasło aplikacji wygenerowane dla konta z weryfikacją dwuetapową. Zapisz je jako sekret środowiska serwera.
- `MAIL_PUBLIC_URL` — publiczny adres HTTPS serwera obsługującego `/mail/verify` i `/mail/unsubscribe`.
- `JWT_SECRET` — własny losowy sekret, co najmniej 32 znaki.

Po restarcie nowy użytkownik otrzyma link ważny przez 24 godziny. Dotychczasowe konta mogą poprosić o link w „Mój profil” → „E-mail”. Przy włączonej poczcie dostęp do rozmów wymaga potwierdzenia adresu. Bez konfiguracji Gmail aplikacja działa w lokalnym trybie bez poczty.

W „Mój profil” → „E-mail” można włączyć powiadomienia. Wiadomość prywatna wywołuje ogólne powiadomienie bez treści rozmowy. Wykładowca będący właścicielem grupy może przygotować i wysłać ogłoszenie z menu grupy lub utworzyć szkic na podstawie własnej wiadomości. Odbiorcy z potwierdzonym adresem i zgodą otrzymują indywidualne wiadomości z linkiem do wypisania się. Raport po wysłaniu pokazuje, ile wiadomości przyjął serwer poczty. Jedna wysyłka grupowa obsługuje do 50 subskrybentów.

[Pomoc Google dotycząca haseł aplikacji](https://support.google.com/accounts/answer/185833)

## Pliki

Dozwolone są zdjęcia i zwykłe dokumenty. Zablokowane są m.in. `exe`, `dmg`, `apk`, `sh`, także gdy niebezpieczne rozszerzenie jest na końcu nazwy (`photo.jpg.exe`). Limit: 1 GB.

## Na żywo

Otwarty czat trzyma WebSocket `/api/channels/{id}/live` z nagłówkiem `Authorization: Bearer`. Serwer wysyła zdarzenie, gdy wiadomość dodano, zmieniono albo usunięto. Zwykłe wysyłanie i historia nadal idą przez HTTP.

## Usuwanie

`DELETE /api/messages/{id}?mode=soft` ukrywa wiadomość w historii i blokuje pobieranie jej załączników. Wiersze wiadomości, załączników i pozycji studenta pozostają w bazie z datą usunięcia. `mode=hard` usuwa te wiersze, reakcje i zapisane pliki. Odpowiedzi pozostają w historii, a ich odwołanie do trwale usuniętej wiadomości jest czyszczone.

Przykładowy przebieg HTTP na lokalnym serwerze (Bash, `curl` i `jq`). Rejestracja wymaga wolnego adresu e-mail.

```bash
API=http://localhost:8080
TOKEN=$(curl -fsS "$API/api/auth/register" -H 'Content-Type: application/json' \
  -d '{"email":"student@example.test","password":"DemoPass123","displayName":"Student Demo"}' | jq -r .token)
CHANNEL=$(curl -fsS "$API/api/channels" -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d '{"name":"Seminar"}' | jq -r .id)
MESSAGE=$(curl -fsS "$API/api/channels/$CHANNEL/messages" -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d '{"body":"Draft"}' | jq -r .id)
curl -fsS "$API/api/channels/$CHANNEL/messages" -H "Authorization: Bearer $TOKEN"
curl -fsS -X PATCH "$API/api/messages/$MESSAGE" -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d '{"body":"Updated"}'
curl -fsS -X DELETE "$API/api/messages/$MESSAGE?mode=soft" -H "Authorization: Bearer $TOKEN"
curl -fsS "$API/api/channels/$CHANNEL/messages" -H "Authorization: Bearer $TOKEN"
curl -fsS -X DELETE "$API/api/messages/$MESSAGE?mode=hard" -H "Authorization: Bearer $TOKEN"
```

## Testy

```bash
# Testy jednostkowe domeny oraz testy serwera z zależnościami w pamięci.
./gradlew :domain:test :server:test :app:assembleDebug

# Utwórz osobną bazę testową raz i uruchom integrację HTTP z PostgreSQL.
docker compose exec postgres createdb -U postgres unimessenger_test
export TEST_DB_URL=jdbc:postgresql://localhost:5432/unimessenger_test
export TEST_DB_USER=postgres
export TEST_DB_PASSWORD=postgres # tylko dla lokalnej bazy z Compose
./gradlew -PincludeAndroid=false :server:test --tests '*PostgresMessengerTest'

# Testy mutacyjne reguł rejestracji i plików.
./gradlew -PincludeAndroid=false :domain:pitest
```

Test PostgreSQL jest pomijany bez `TEST_DB_URL`. Konto bazy testowej potrzebuje prawa do tworzenia schematów. Test wykonuje żądania HTTP przez Ktor, sprawdza wiersze i plik po obu rodzajach usuwania oraz usuwa własny schemat po zakończeniu. Raporty JUnit są w `domain/build/reports/tests/test` i `server/build/reports/tests/test`, a raport PIT w `domain/build/reports/pitest`.

## Zostawione na później

- panel administratora
