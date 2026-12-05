# Interfejs UniMessenger

Interfejs aplikacji Android jest napisany w Kotlinie i korzysta z układów XML, View Binding oraz komponentów Material 3. Ekrany współpracują z warstwą ViewModel i repozytorium obsługującym komunikację z API. Teksty interfejsu są w języku angielskim.

## Ekrany

- **Logowanie i rejestracja:** wspólny znak aplikacji, zaokrąglone pola, możliwość wyświetlenia hasła, komunikaty o błędach i wskaźniki postępu. Formularze można przewijać, a aktywne pole jest przesuwane nad klawiaturę. Wymagania dotyczące hasła są widoczne tylko podczas rejestracji.
- **Rejestracja wykładowcy:** po wybraniu konta wykładowcy formularz umożliwia przejście do weryfikacji sześciocyfrowym kodem przypisanym do adresu e-mail.
- **Lista rozmów:** karty z ikoną, nazwą i typem rozmowy. Długie nazwy zajmują najwyżej dwa wiersze, a dalsza część tekstu jest skracana wielokropkiem. Ekran obsługuje pustą listę, ładowanie i ponowienie pobierania po błędzie oraz udostępnia tworzenie grupy, wybór wykładowcy, profil i wylogowanie.
- **Czat:** odrębne kolory i położenie wiadomości przychodzących i wychodzących, zawijanie długich treści oraz nazw plików, pole wiadomości nad klawiaturą. Dostępne są odpowiedzi, reakcje, kopiowanie tekstu, wyszukiwanie, załączniki oraz edycja i usuwanie własnych wiadomości. Menu jest dostępne również po przytrzymaniu wiadomości. Okno usuwania rozróżnia ukrycie dla wszystkich uczestników i trwałe usunięcie.
- **Profil i okna dialogowe:** profil wyświetla rolę, adres e-mail i jednostkę, jeśli jest przypisana do konta. Umożliwia zmianę nazwy wyświetlanej i otwarcie ustawień poczty. Formularz profilu ma osobny układ XML. Okna dialogowe korzystają ze wspólnego motywu Material i przewijanych formularzy.

Dostępność operacji zależy od konta i uprawnień sprawdzanych przez serwer.

## Motywy i style

Motyw jasny wykorzystuje jasne tło, ciemny tekst i niebieskie akcenty. Osobna paleta nocna określa kolory tła, powierzchni, tekstu, pól i wiadomości dla trybu ciemnego.

Wspólne style definiują wygląd pól formularzy, przycisków, nagłówków, komunikatów o błędach i okien dialogowych. Ikony, zaokrąglone tła oraz delikatny wzór czatu znajdują się w zasobach `drawable`.

## Najważniejsze pliki

Ścieżki są podane względem katalogu głównego projektu.

| Plik lub katalog | Przeznaczenie |
| --- | --- |
| `app/src/main/res/layout/activity_login.xml` | Formularz logowania |
| `app/src/main/res/layout/activity_register.xml` | Rejestracja studenta i wykładowcy |
| `app/src/main/res/layout/activity_channels.xml` | Lista rozmów i dostępne działania |
| `app/src/main/res/layout/item_channel.xml` | Karta rozmowy |
| `app/src/main/res/layout/activity_chat.xml` | Nagłówek czatu, historia i pole wiadomości |
| `app/src/main/res/layout/item_message.xml` | Wiadomość, cytat, załączniki i reakcje |
| `app/src/main/res/layout/dialog_profile.xml` | Formularz profilu |
| `app/src/main/res/values/colors.xml` | Paleta motywu jasnego |
| `app/src/main/res/values-night/colors.xml` | Paleta motywu ciemnego |
| `app/src/main/res/values/themes.xml` | Wspólne style Material |
| `app/src/main/res/values/strings.xml` | Angielskie teksty interfejsu |
| `app/src/main/res/drawable/` | Ikony, tła i kształty wiadomości |
| `app/src/main/java/com/university/messenger/ui/WindowLayout.kt` | Odstępy od pasków systemowych i klawiatury oraz przewijanie aktywnego pola |
| `app/src/main/java/com/university/messenger/ui/DialogLayout.kt` | Przewijane formularze w oknach dialogowych |
| `app/src/main/java/com/university/messenger/ui/channels/ChannelListActivity.kt` | Lista rozmów, profil i powiązane okna dialogowe |
| `app/src/main/java/com/university/messenger/ui/chat/ChatActivity.kt` | Obsługa czatu, menu wiadomości i szerokości wyświetlanego tekstu |

## Weryfikacja

Polecenia uruchamiane z katalogu głównego projektu w PowerShell:

```powershell
.\gradlew.bat :domain:test :server:test :app:assembleDebug
.\gradlew.bat :app:lintDebug
.\gradlew.bat :domain:pitest
```

Test integracyjny PostgreSQL wymaga osobnej bazy testowej i zmiennych `TEST_DB_URL`, `TEST_DB_USER` oraz `TEST_DB_PASSWORD`. Test tworzy własny schemat i usuwa go po zakończeniu. Instrukcje uruchomienia aplikacji i serwera znajdują się w [README.md](README.md).

Potwierdzone wyniki wcześniejszych uruchomień:

- 29 testów zakończyło się powodzeniem, bez pominięć, w tym test integracyjny PostgreSQL i dwa testy regresyjne przesyłania plików.
- Kompilacja `:app:assembleDebug` zakończyła się powodzeniem.
- Ostatni dostępny raport Android Lint zawiera 0 błędów i 14 ostrzeżeń.
- PIT wykrył 41 z 43 mutacji (95%). Pokrycie linii wyniosło 43/43 (100%) dla analizowanych klas `RegistrationRules` i `FileUploadPolicy`; wynik nie obejmuje całej aplikacji.

W emulatorze API 37 sprawdzono motyw jasny i ciemny, logowanie, formularze rejestracji, przejście do kodu wykładowcy, listę rozmów, profil i ustawienia poczty. Zweryfikowano również długie wiadomości, odpowiedzi, reakcje i wysyłanie wiadomości. Przy rozmiarze ekranu 320 × 568 dp sprawdzono przewijanie formularzy oraz dostępność pól i przycisków przy otwartej klawiaturze.

Pliki TXT i PNG zostały przesłane i pobrane przez aplikację przy użyciu lokalnego serwera Ktor i oddzielnej bazy PostgreSQL. Pobrane dane były identyczne z oryginałami. Szczegóły znajdują się w [server/ATTACHMENTS.md](server/ATTACHMENTS.md).

### Zakres nieobjęty weryfikacją

Ręczne sprawdzenie nie obejmowało plików o rozmiarze zbliżonym do limitu 1 GB ani działania na fizycznym telefonie. Dla poczty sprawdzono komunikat o niedostępnej konfiguracji serwera, ale nie wysyłanie rzeczywistych wiadomości przez Gmail. Przeprowadzone kontrole nie obejmują wszystkich kombinacji działań i konfiguracji systemu.