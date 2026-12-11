# CodeLobby Data Scraper

Scraper zadań programistycznych dla projektu [CodeLobby](https://github.com/CodeLobbyStudio),
napisany w **Java 21** z wykorzystaniem **Maven**. Pobiera zadania z LeetCode przez
GraphQL, zapisuje je we wspólnym formacie JSON, a następnie pozwala przygotować
propozycję opisu, przykładów i testów przy użyciu AI oraz paczkę do importu do CodeLobby.

**Obecna wersja: `0.2.0-SNAPSHOT` — prototyp generujący szkice wymagające przeglądu.**
Każdy szkic i manifest eksportu ma status `NEEDS_REVIEW`. Poprawne wykonanie polecenia
nie potwierdza zgodności nowego opisu z oryginałem ani poprawności testów.
Znane problemy opisano w sekcji [Ograniczenia i znane błędy](#ograniczenia-i-znane-błędy).

## Możliwości

- Pełny przebieg jednego zadania przez `run`: pobranie, kontrola zgodności, AI, walidacja i eksport.
- Pobieranie pojedynczych zadań lub katalogu LeetCode z filtrowaniem po trudności i tagu.
- Zachowanie odpowiedzi źródłowej, pochodzenia zadania i osobnego znormalizowanego JSON-a.
- Korzystanie z zapisanego źródła bez ponownego pobierania danych.
- Wybór backendu AI: Gemini albo lokalny serwer Ollama.
- Przygotowanie przez model tytułu, opisu, przykładów i propozycji testów publicznych oraz ukrytych.
- Kontrola struktury, typów i integralności zapisanego oryginału.
- Eksport do formatu uniwersalnego oraz profilu Java używanego przez CodeLobby.
- Rozszerzanie źródeł, backendów AI, weryfikatorów i eksporterów przez osobne interfejsy.

Przepływ danych:

```text
LeetCode GraphQL → odpowiedź źródłowa → Problem JSON → redakcja → plan → testy → recenzja AI → szkic → eksport
```

Scraper nie uruchamia rozwiązań studentów i nie wykonuje importu do bazy danych.
Środowisko wykonawcze oraz aplikacja CodeLobby są osobnymi elementami projektu.

## Wymagania i budowanie

- JDK 21 lub nowszy; kompilacja korzysta z `--release 21`.
- Maven 3.9 lub nowszy.
- Internet do pobrania zależności Maven i nowych zadań z LeetCode.
- Dla Gemini: klucz API i dostęp do odpowiedniego modelu w projekcie Google.
- Dla Ollama: uruchomiony serwer i pobrany lokalny model.

Polecenia w przykładach zakładają **Bash** i uruchomienie z głównego katalogu repozytorium.

```bash
java -version
mvn -version
mvn -B -ntp clean verify
```

Wynikiem jest JAR z zależnościami:

```bash
java -jar target/codelobby-scraper.jar --help
java -jar target/codelobby-scraper.jar backends
```

Testy automatyczne korzystają z własnych danych demonstracyjnych, atrap usług
oraz lokalnego serwera HTTP. Nie wymagają kluczy API, działających modeli, bazy
ani uruchomionego CodeLobby i nie wykonują zewnętrznych wywołań AI.

## Jedno polecenie dla całego przebiegu

Po zbudowaniu JAR-a i uruchomieniu lokalnej Ollamy z pobranym `qwen3:14b`:

```bash
java -jar target/codelobby-scraper.jar run \
  --source https://leetcode.com/problems/valid-parentheses/ \
  --target codelobby-java-v1
```

Alternatywnie wskaż adapter i identyfikator zadania:

```bash
java -jar target/codelobby-scraper.jar run \
  --source leetcode --slug valid-parentheses \
  --target universal-v1
```

`run` domyślnie używa lokalnej Ollamy, modelu `qwen3:14b`, języka Java, locale `pl`,
3 testów publicznych, 7 ukrytych, limitu 12000 tokenów wyjścia i timeoutu 900 sekund
na każde żądanie AI. Przykładów nie trzeba zatwierdzać w trakcie pracy.

`run` dopuszcza domyślnie jedną korektę etapu `cases`, jeśli wykryto powtórzone
wejścia testowe, brak nowych przykładów po selekcji, błędny typ lub zakres liczbowy,
niedozwolone porównanie albo przekroczenie limitu jawnych danych.
Model dostaje poprzednią odpowiedź i konkretny błąd,
a dla wadliwej wartości także lokalizację pola i wymagany schemat.
Opis, plan i przypisania pozostają zachowane. Wszystkie te błędy korzystają ze
wspólnego limitu jednej korekty. Aplikacja nie zmienia niejawnie typów, nie obcina
wartości i nie poprawia samodzielnie wyników testów.
Sam ten mechanizm zwiększa liczbę żądań z czterech do pięciu. Opcja
`--case-repair-attempts 0` albo `caseRepairAttempts: 0` w konfiguracji wyłącza korektę.
Nie ponawiamy w ten sposób błędów połączenia.

Generowane argumenty i wyniki przykładów/testów mają limit 128 elementów pojedynczej
tablicy i 1024 punktów kodowych pojedynczego napisu (`bounded-inline-v1`). Schematy,
prompty i walidator stosują te same limity. Plan pokrycia wybiera reprezentatywne
wejścia mieszczące się w jawnych literałach JSON, zamiast wymagać wypisania np.
30000 liczb. Oryginalne constraints pozostają bez zmian. Te małe zestawy nie
weryfikują zachowania przy maksymalnym rozmiarze danych ani złożoności algorytmu.
Nie dodano generatora dużych wejść ani obliczania oczekiwanych wyników bez AI.

Niepełna odpowiedź Ollamy nadal odrzuca próbę. Audyt zachowuje teraz także odebraną,
ale odrzuconą odpowiedź, w tym `done_reason` i liczniki tokenów. `OUTPUT_LIMIT`
odróżnia wyczerpanie wyjścia od braku tekstu i innych nieobsługiwanych odpowiedzi.
Nie próbujemy uznać fragmentu JSON za pełne zadanie ani ponawiać go bez ograniczeń.

Jeżeli recenzja zgłosi `FAIL` lub `UNCERTAIN` dla poprawności testów albo pokrycia,
a opis, ograniczenia i przykłady uzyskają `PASS`, `run` wykonuje jedną poprawę testów
na podstawie uwag recenzenta, a potem osobną ponowną recenzję. Etap `test-repair`
może zwrócić tylko testy: opis, przykłady, plan, ID i widoczność pozostają zachowane.
Niepoprawna poprawka lub druga negatywna recenzja kończy przebieg błędem.
Opcja `--review-repair-attempts 0` albo `reviewRepairAttempts: 0` wyłącza tę korektę.
Domyślny limit to 1. Oba mechanizmy łącznie dają maksymalnie siedem żądań AI;
każde ma osobny timeout i budżet tokenów. Wszystkie próby pozostają w audycie.

Program wypisuje aktualny etap i zapisuje wyniki w unikalnym `work/runs/leetcode-...`.
Można podać `--output`, ale wskazany katalog musi być nowy lub pusty.
Istniejące dane nie są nadpisywane. `run` obejmuje jedno zadanie;
do dobierania kandydatów i przetwarzania wielu zadań służy `batch` opisany poniżej.

Konfigurację można ustawić jednorazowo:

```bash
cp scraper-config.example.json scraper-config.json
```

Edytuj wartości modelu, testów i limitów w tym pliku. Jest automatycznie wczytywany
z bieżącego katalogu i ignorowany przez Git. Opcja `--config inny-plik.json` wskazuje
konfigurację jawnie; jej brak lub błędna zawartość powoduje błąd przed pobieraniem.
Plik może zawierać tylko część ustawień. Nieznane pola i wersje schematu są odrzucane.

Priorytet dla `run`: **argument CLI → zmienna środowiskowa → plik → wartość domyślna**.
Zmienne środowiskowe to `SCRAPER_AI_BACKEND`, `SCRAPER_AI_MODEL`,
`SCRAPER_AI_THINKING_LEVEL` i `OLLAMA_BASE_URL`. Pozostałe wartości pochodzą z CLI
lub pliku. Model zapisany w pliku dotyczy backendu z tego pliku; po zmianie backendu
z CLI lub środowiska używany jest domyślny model nowego dostawcy, chyba że podasz
`--model` lub `SCRAPER_AI_MODEL`. Nie ma automatycznego fallbacku między dostawcami.
Klucz Gemini nadal pochodzi wyłącznie z `GEMINI_API_KEY`, poza plikiem konfiguracji.

Przed AI eksporter sprawdza znane ograniczenia, np. typy i liczbę parametrów.
Wymagania oceniania wybranego formatu są dopisywane do wszystkich promptów AI
i wpływają na fingerprint generacji. Typy zgodne z runnerem nie dowodzą zgodności
semantyki oceniania: kolejność wyników, alternatywne odpowiedzi i tolerancje
wymagają oceny na podstawie oryginalnego polecenia. Wynik nadal ma `NEEDS_REVIEW`.

W katalogu przebiegu znajdziesz `pipeline-report.json`, `pipeline-settings.json`,
`raw/`, `normalized/` oraz — zależnie od osiągniętego etapu — `ai-attempts/`,
`drafts/`, `validation.json` i `export/`. Raport wskazuje etap awarii i ścieżki
ukończonych artefaktów. `pipeline-settings.json` zapisuje publiczną tożsamość
backendu i opcje generowania, bez kluczy API. Po awarii można użyć zachowanych
plików z dotychczasowymi poleceniami `generate`, `verify` i `export`.

## Automatyczne pobieranie wielu zadań

Po ustawieniu modelu w `scraper-config.json` wystarczą źródło, format i liczba
eksportów. Nie trzeba przygotowywać listy nazw:

```bash
java -jar target/codelobby-scraper.jar batch \
  --source leetcode --target codelobby-java-v1 \
  --count 50 --max-attempts 100 \
  --output work/batch-50
```

`--count` oznacza liczbę gotowych eksportów `NEEDS_REVIEW`, a nie kandydatów
ani zadań o udowodnionej poprawności. Domyślna wartość to 50. `--max-attempts`
ogranicza łączną liczbę uruchomień pipeline; domyślnie wynosi dwukrotność celu,
maksymalnie 1000. Obowiązuje `1 <= count <= max-attempts <= 1000`.
Pominięcia, odrzucenia AI, awarie i powtórzenia przerwanych prób zużywają ten sam
budżet. Każda próba ma dodatkowo istniejące limity korekt i timeoutów AI.

Opcjonalnie filtruj katalog przez `--difficulty EASY` i `--tag math` (slug tagu
źródła). Adapter LeetCode pomija zadania płatne, a batch usuwa powtórzone referencje.
Odkrywanie korzysta z kategorii algorytmicznej, aby zadania SQL nie zużywały budżetu
Java. Listy, drzewa i nieobsługiwane kontrakty nadal mogą zostać pominięte po pobraniu.
Na początku zapisuje uporządkowaną listę maksymalnie `max-attempts` kandydatów;
przy wznowieniu nie pobiera ponownie katalogu, jeżeli ta lista jest już zapisana.
Kolejność pochodzi ze źródła. Nie ma globalnej deduplikacji między różnymi batchami.

Praca jest sekwencyjna i korzysta z tego samego `PipelineService` co `run`.
Niezgodny kontrakt zostaje pominięty przed AI, a odrzucony wynik pozwala przejść
do kolejnego kandydata. Brak połączenia, timeout, limity API, błędy uwierzytelnienia,
awaria serwera lub eksportu wstrzymują batch. Nie ma automatycznego przełączania
na inny model. Pozostałe filtry zgodności są takie jak dla `run`; zadania z mutacją
argumentów, dowolną kolejnością wyników lub dodatkowymi regułami oceniania nadal
wymagają przeglądu zgodności z runnerem. Sama obsługiwana sygnatura nie wystarcza.
Eksporter CodeLobby odrzuca przed AI jawne sekcje `Custom Judge:` i wskazane
w oryginale zezwolenie na dowolną kolejność odpowiedzi. Chroni to m.in. przed
eksportem testów sprawdzających wyłącznie liczbę usuniętych elementów, gdy zadanie
wymaga również sprawdzenia zmodyfikowanej tablicy. To konserwatywne rozpoznawanie
jawnych angielskich sformułowań, a nie pełny analizator semantyki każdego zadania.

Po przywróceniu usługi lub ponownym uruchomieniu komputera:

```bash
java -jar target/codelobby-scraper.jar batch --resume work/batch-50
```

`--resume` podaje się samodzielnie. Używa zapisanego modelu, opcji, promptu i limitów;
nie wczytuje bieżącego `scraper-config.json` ani domyślnych zmiennych wyboru modelu.
Klucz API jest nadal pobierany ze środowiska. Zmiana tożsamości backendu, np.
endpointu lub ustawień losowania Ollamy, blokuje wznowienie do czasu przywrócenia
oryginalnej konfiguracji. Nie można zwiększać budżetu tego samego batcha.
Do wznowienia używaj tego samego wydania scrapera i tej samej wersji modelu;
program sprawdza jego nazwę i konfigurację, ale nie identyfikuje wag lokalnego modelu.

Każda próba dostaje osobny `tasks/attempt-NNNN/` z raportem pipeline, źródłem,
audytem i eksportem. Ponawiana próba zaczyna całe zadanie od początku w nowym
katalogu. Nie nadpisuje nieudanej próby. Przerwane zadanie zużywa już przydzieloną
próbę. Jeśli pipeline zdążył zapisać końcowy sukces, ale batch nie zapisał wyniku,
wznowienie odzyskuje ten eksport bez ponownego generowania.

`batch-report.json` jest atomowym punktem wznowienia oraz indeksem eksportów.
Zawiera plan, referencje, historię prób i względne ścieżki `exportPath`.
Nie przekazuj całego raportu do API tworzenia zadania — payloady CodeLobby to
`create-task.json` we wskazanych katalogach eksportów. Nie zmieniono ich formatu.
Sumy SHA-256 wykrywają brakujące lub zmienione ukończone eksporty przed kontynuacją.
Blokada systemowa zapobiega równoczesnej pracy dwóch procesów w jednym katalogu;
pozostały plik `.batch.lock` nie wymaga usuwania po restarcie.

| Stan końcowy | Znaczenie | Kod wyjścia |
| --- | --- | --- |
| `COMPLETED` | Osiągnięto cel eksportów | 0 |
| `BUDGET_EXHAUSTED` | Wykorzystano limit prób | 3 |
| `SOURCE_EXHAUSTED` | Skończyła się zapisana lista kandydatów | 3 |
| `PAUSED` | Usługa lub eksport wymaga przywrócenia, potem `--resume` | 4 |
| `INTERRUPTED` | Obsłużone przerwanie; wyniki zachowano | 130 |

Nieobsłużony błąd konfiguracji lub zapisu kończy polecenie kodem 1; błędna składnia
CLI kodem 2. Nagłe zabicie procesu może pozostawić `RUNNING` albo `DISCOVERING`;
nie oznacza to, że proces nadal działa. `--resume` sprawdza taki stan pod blokadą.
Gdy budżet już się skończył, wznowienie nie uruchomi dodatkowego AI.
Bez `--output` program tworzy unikalny katalog pod `work/batches/` i wypisuje ścieżkę.
Przechowuj katalog całego batcha do czasu zakończenia i przeglądu eksportów.

Batch nie importuje danych do bazy i nie dodaje niezależnej kontroli semantyki,
wyników ani ograniczeń zapisanych w języku naturalnym. Recenzja AI pozostaje opinią.

## Ręczny przebieg z lokalnym modelem Ollama

### 1. Uruchomienie modelu

Zainstaluj Ollama zgodnie z [instrukcją dla swojego systemu](https://docs.ollama.com/).
Konfiguracja przyspieszenia GPU zależy od sprzętu i sterowników:
[obsługa GPU](https://docs.ollama.com/gpu).

Jeżeli serwer nie jest już uruchomiony jako usługa, uruchom go w osobnym terminalu:

```bash
OLLAMA_NO_CLOUD=1 OLLAMA_HOST=127.0.0.1:11434 ollama serve
```

Pozostaw ten terminal otwarty. Gdy korzystasz z usługi systemowej, ustaw jej zmienne
środowiskowe w konfiguracji usługi i uruchom ją ponownie. Zmienne ustawione w innym
terminalu nie zmieniają środowiska już działającego serwera.

W terminalu przeznaczonym do pracy ze scraperem pobierz model i sprawdź połączenie:

```bash
ollama pull qwen3:14b
curl --fail --silent --show-error http://127.0.0.1:11434/api/version
ollama run qwen3:14b "Odpowiedz krótko po polsku: czy jesteś gotowy?"
ollama ps
```

`ollama ps` pokazuje załadowane modele i wykorzystanie CPU/GPU. Dobierz wielkość
modelu do dostępnej pamięci. `qwen3:14b` jest domyślną nazwą modelu w adapterze,
a nie wymaganiem sprzętowym aplikacji. Inny model można wskazać przez `--model`.

Lokalne generowanie nie wymaga klucza API. Po pobraniu modelu etap AI może działać
bez internetu. `OLLAMA_NO_CLOUD=1` wyłącza funkcje chmurowe serwera Ollama.

### 2. Pobranie jednego zadania

Utwórz osobny katalog przebiegu, aby oddzielić wyniki od wcześniejszych prób:

```bash
mkdir -p work
SCRAPER_RUN="$(mktemp -d "$PWD/work/local-XXXXXX")"
printf 'Katalog przebiegu: %s\n' "$SCRAPER_RUN"

java -jar target/codelobby-scraper.jar fetch \
  --slug valid-parentheses \
  --output "$SCRAPER_RUN"
```

Powstaną między innymi `raw/leetcode/valid-parentheses.json`,
`normalized/leetcode-20.json` i `fetch-report.json`.
Zachowaj ten sam terminal dla kolejnych poleceń, aby zmienna `SCRAPER_RUN` była dostępna.

### 3. Generowanie szkicu i propozycji testów

Nowy przebieg wykonuje kolejno cztery niezależne żądania do wybranego modelu:
redakcję opisu, plan pokrycia reguł, przykłady i testy oraz recenzję całej propozycji.
Recenzent otrzymuje oryginalną specyfikację. `FAIL` lub `UNCERTAIN` odrzuca próbę;
nie powstaje wtedy szkic w `drafts/`. Wynik `PASS` dopuszcza wyłącznie szkic do
przeglądu człowieka i nie stanowi dowodu poprawności.


```bash
java -jar target/codelobby-scraper.jar generate \
  --input "$SCRAPER_RUN/normalized/leetcode-20.json" \
  --backend ollama \
  --model qwen3:14b \
  --ollama-url http://127.0.0.1:11434 \
  --thinking-level default \
  --locale pl \
  --language JAVA \
  --public-tests 2 \
  --hidden-tests 3 \
  --max-output-tokens 12000 \
  --request-timeout-seconds 900 \
  --output "$SCRAPER_RUN"
```

Adapter używa `/api/chat`, odpowiedzi bez streamingu i JSON Schema w polu `format`.
Ustawia kontekst na 16 384 tokeny. `--thinking-level default` zachowuje ustawienia
rozumowania modelu; jawne poziomy `low`, `medium`, `high` i `xhigh` są odrzucane
dla Ollama. Podana opcja nadpisuje także ewentualną zmienną środowiskową z poziomem Gemini.

Po komunikacie `Generated:` lub `Reused:` możesz przejść do następnego kroku.
Po błędzie generowania nie wykonuj dalszych poleceń na nieistniejącym szkicu.

### 4. Weryfikacja i eksport

W świeżo utworzonym katalogu przebiegu powinien znajdować się jeden szkic:

```bash
drafts=("$SCRAPER_RUN"/drafts/*.json)
SCRAPER_DRAFT="${drafts[0]}"
printf 'Szkic: %s\n' "$SCRAPER_DRAFT"

java -jar target/codelobby-scraper.jar verify \
  --input "$SCRAPER_DRAFT" \
  --output "$SCRAPER_RUN/validation.json"

java -jar target/codelobby-scraper.jar export \
  --input "$SCRAPER_DRAFT" \
  --target codelobby-java-v1 \
  --output "$SCRAPER_RUN/export/codelobby"
```

Jeżeli w `drafts/` jest więcej plików, wskaż ręcznie ścieżkę podaną przez właściwe
wywołanie `generate`. Przed przekazaniem paczki przejrzyj oryginał, opis, przykłady,
testy i raport. Powodzenie kontroli technicznych nie potwierdza gotowości zadania do oceniania.

## Korzystanie z Gemini

Domyślny backend aplikacji to `gemini`, a domyślny model to `gemini-4-hydrogen`.
Implementacja korzysta z Interactions API pod `/v1beta/interactions`
i nagłówka `Api-Revision: 2026-05-20`.

Utwórz klucz w [Google AI Studio](https://aistudio.google.com/apikey)
i ustaw `GEMINI_API_KEY` w środowisku procesu. Przykład dla Bash, bez zapisywania
wartości klucza w historii poleceń:

```bash
read -r -s -p "Wklej klucz Gemini API i naciśnij Enter: " GEMINI_API_KEY
printf '\n'
export GEMINI_API_KEY
```

Program nie ładuje automatycznie pliku `.env`. Nie zapisuj klucza w repozytorium,
promptach ani plikach zadań. Aplikacja nie rozpoznaje planu rozliczeniowego projektu;
wywołania podlegają zasadom, limitom i cenom dostawcy. Jeśli chcesz korzystać
wyłącznie z bezpłatnego dostępu, sprawdź konfigurację projektu w Google AI Studio.

Przykład z osobnym katalogiem roboczym:

```bash
java -jar target/codelobby-scraper.jar fetch \
  --slug valid-parentheses \
  --output work/gemini

java -jar target/codelobby-scraper.jar generate \
  --input work/gemini/normalized/leetcode-20.json \
  --backend gemini \
  --model gemini-4-hydrogen \
  --thinking-level high \
  --locale pl \
  --language JAVA \
  --public-tests 2 \
  --hidden-tests 3 \
  --max-output-tokens 16000 \
  --request-timeout-seconds 300 \
  --output work/gemini
```

Dalsze kroki `verify` i `export` są takie same jak dla Ollama. Wskaż szkic wypisany
przez `generate`. `--model` pozwala wybrać inny model obsługujący używany protokół,
JSON Schema i wybrany poziom rozumowania. Sama zmiana nazwy nie zapewnia zgodności z API.

### Diagnostyka Gemini

```bash
java -jar target/codelobby-scraper.jar check-gemini --model gemini-4-hydrogen
java -jar target/codelobby-scraper.jar check-gemini --model gemini-4-hydrogen --structured
java -jar target/codelobby-scraper.jar check-gemini --model gemini-4-hydrogen --api-version v1
```

Każde polecenie wykonuje **jedno rzeczywiste wywołanie modelu**, z limitem 1024 tokenów
wyjścia i poziomem rozumowania `low`. Nie czyta zadań, nie tworzy szkiców i nie zapisuje
wyników do `work`. Opcja `--structured` sprawdza małą odpowiedź JSON Schema.
`--api-version v1` zmienia endpoint wyłącznie tego testu, a nie generatora.

Przy błędach HTTP program pokazuje dostępne pola `error.code`, `error.status`
i `error.message`, ograniczając długość i maskując dane uwierzytelniające.
Surowe dokumenty błędów i strony HTML nie są zapisywane. Udany test połączenia
nie gwarantuje powodzenia pełnego generowania.

## Polecenia i konfiguracja

| Polecenie | Działanie |
| --- | --- |
| `run` | Pełny przebieg jednego zadania do wybranego formatu, z konfiguracją JSON |
| `fetch` | Pobranie zadań i zapis wspólnego modelu JSON |
| `generate` | Opracowanie jednego znormalizowanego zadania przez wybrany model |
| `verify` | Kontrola struktury i typów szkicu |
| `export` | Lokalny eksport do wskazanego profilu |
| `backends` | Lista zarejestrowanych backendów i ich modeli domyślnych, bez sieci |
| `check-gemini` | Małe żądanie diagnostyczne do Gemini |

Szczegóły opcji:

```bash
java -jar target/codelobby-scraper.jar run --help
java -jar target/codelobby-scraper.jar fetch --help
java -jar target/codelobby-scraper.jar generate --help
java -jar target/codelobby-scraper.jar export --help
```

Poniższe wartości dotyczą dotychczasowego `generate`, które nie wczytuje pliku
`scraper-config.json`. Jego priorytet to **argument CLI → zmienna środowiskowa → wartość domyślna**.

| Opcja | Zmienna środowiskowa | Domyślnie |
| --- | --- | --- |
| `--backend` | `SCRAPER_AI_BACKEND` | `gemini` |
| `--model` | `SCRAPER_AI_MODEL` | Gemini: `gemini-4-hydrogen`; Ollama: `qwen3:14b` |
| `--thinking-level` | `SCRAPER_AI_THINKING_LEVEL` | `default`: Gemini używa `high`, Ollama ustawień modelu |
| `--ollama-url` | `OLLAMA_BASE_URL` | `http://localhost:11434` |

`SCRAPER_AI_MODEL` jest wspólne dla backendów. Przy zmianie dostawcy podaj odpowiedni
`--model` albo usuń tę zmienną. `GEMINI_API_KEY` jest odczytywany tylko przez klienta Gemini.
Ollama nie wymaga klucza. Tagi modeli zawierające `-cloud` lub kończące się `:cloud`
są odrzucane. Dodatkowe wyłączenie funkcji chmurowych wymaga konfiguracji serwera Ollama.

Pozostałe ustawienia `generate`:

| Opcja | Domyślnie | Zakres / znaczenie |
| --- | --- | --- |
| `--locale` | `pl` | Język treści, np. `pl` lub `en` |
| `--language` | `JAVA` | W tej wersji obsługiwana jest tylko Java |
| `--public-tests` | `3` | Co najmniej 1 test publiczny |
| `--hidden-tests` | `7` | Co najmniej 0; łącznie maksymalnie 50 testów |
| `--max-output-tokens` | `16000` | 1000–32000; może obejmować także rozumowanie modelu |
| `--request-timeout-seconds` | `180` | 1–1800 sekund |
| `--output`, `-o` | `work` | Katalog żądań, odpowiedzi i szkiców |
| `--prompt-file` | Brak | Dodatkowe wymagania redakcyjne, plik do 32 000 bajtów |

Dodatkowy prompt jest dopisywany do stałych wymagań zachowania semantyki.
Program nie wykonuje automatycznego przełączenia dostawcy ani modelu. Każdy z czterech
etapów wykonuje jedną próbę HTTP; timeout i limit tokenów dotyczą pojedynczego etapu.
Pełna generacja może zatem wykonać cztery wywołania i zużyć cztery budżety wyjścia.
W Gemini wszystkie wywołania podlegają limitom i rozliczeniom projektu.
Limit tokenów nie jest limitem wydatków konta.
HTTP bez TLS jest dozwolone tylko dla `localhost` i `127.0.0.1`; inny host wymaga HTTPS.

### Ustawienia losowania Ollama

Adapter jawnie przesyła poniższe parametry. Są to wartości startowe dla Qwen3
z rozumowaniem; dla innych modeli należy je dobrać według ich dokumentacji.

| Zmienna środowiskowa scrapera | Domyślnie |
| --- | --- |
| `SCRAPER_OLLAMA_TEMPERATURE` | `0.6` |
| `SCRAPER_OLLAMA_TOP_P` | `0.95` |
| `SCRAPER_OLLAMA_TOP_K` | `20` |
| `SCRAPER_OLLAMA_MIN_P` | `0` |
| `SCRAPER_OLLAMA_SEED` | `42` |

Parametry są zapisane bez sekretów w tożsamości backendu i uczestniczą w cache.
Seed ułatwia porównywanie prób, ale nie gwarantuje identycznych wyników na różnych
wersjach Ollama, modelu i sprzętu. Digest modelu nie jest obecnie automatycznie
pobierany; po podmianie wag pod tym samym tagiem użyj nowego katalogu wyjściowego.

### Pobieranie katalogu

```bash
java -jar target/codelobby-scraper.jar fetch \
  --limit 10 --difficulty EASY --tag array --output work/catalog
```

- `--source`: obecnie wyłącznie `leetcode`.
- `--slug`: pojedyncze identyfikatory, rozdzielone przecinkiem lub podane wielokrotnie.
- `--limit`: domyślnie 10, zakres 1–1000; dotyczy wyboru z katalogu.
- `--difficulty`: `EASY`, `MEDIUM` albo `HARD`; domyślnie bez filtra.
- `--tag`: slug tagu LeetCode; domyślnie bez filtra.
- `--request-interval-ms`: domyślnie 1500, zakres 500–60000.
- `--refresh`: ponowne pobranie odpowiedzi źródłowej zamiast odczytu cache.

`--slug` pomija wybór z katalogu. Zadania płatne są odrzucane. Adapter obsługuje
paginację i ograniczone ponowienia 429/5xx z uwzględnieniem `Retry-After`.
Nie ponawia 403 ani nie obchodzi CAPTCHA. Raport jest aktualizowany po każdym zadaniu;
niepowodzenie jednego rekordu nie blokuje pozostałych.

## Pliki i cache

```text
work/<przebieg>/
├── raw/leetcode/<slug>.json             # odpowiedź źródłowa
├── normalized/leetcode-<id>.json        # Problem, schemaVersion 1.0
├── fetch-report.json                   # raport bieżącego pobierania
├── generation-requests/<rewizja>.json   # prompt, opcje, backend i hashe, bez klucza
├── ai-responses/<rewizja>.json          # audyt ukończonego przebiegu AI
├── ai-attempts/<rewizja>/<UUID>.json    # osobny audyt każdej zakończonej lub odrzuconej próby
├── drafts/<rewizja>.json                # ProblemDraft po kontroli strukturalnej
└── rejected/<rewizja>.json              # szkic odrzucony przez kontrolę strukturalną
```

Nie wszystkie katalogi powstają w każdym przebiegu. `ai-attempts` zapisuje żądania
etapów (bez nagłówków uwierzytelniających), uzyskane odpowiedzi i opinię recenzenta.
Odrzucona próba ma skrócony raport `rejected/<rewizja>.generation.json` wskazujący
konkretny audyt. Poprzednie próby nie są nadpisywane. Błąd HTTP nie zapisuje surowego
body dostawcy. Awaria procesu lub przerwanie mogą nastąpić przed zapisem audytu;
nie jest to transakcyjny dziennik każdego wysłanego żądania.

Ponowne `fetch` korzysta z odpowiedzi źródłowej i ponownie wykonuje normalizację.
`generate` używa zapisanego szkicu, jeżeli zgadza się fingerprint oryginału, promptu,
backendu, opcji i kontraktu generatora (wersja, prompty etapów i schematy).
Odczyt cache nie wymaga działającego modelu ani klucza API.

- Identyczne `generate` nie jest kolejną niezależną próbą AI.
- Do osobnego eksperymentu wybierz nowy katalog wyjściowy; zmiana promptu lub opcji także zmienia rewizję.
- `--refresh` dotyczy pobierania, a nie generowania AI.
- Po zmianie schematu odpowiedzi lub logiki generatora trzeba odpowiednio zmienić jego wersję w cache.
- Połączenie lub zapis mogą się nie powieść po wykonaniu żądania; ponowienie może oznaczać nowe wywołanie modelu.
- Unikaj równoczesnego zapisu kilku procesów do tego samego katalogu roboczego.

Katalogi `work/`, `export/`, `target/`, `examples/` i plik `.env` są pomijane przez `.gitignore`.
Dane do przekazania zespołowi przygotowuje się osobno; klucze pozostają poza repozytorium.

## Weryfikacja i znaczenie statusów

| Kontrola | Obecny stan |
| --- | --- |
| Wersja formatu, wymagane pola, unikalne ID, liczba testów | Wykonywana |
| Liczba i typy argumentów oraz typ wyników | Wykonywana |
| Integralność oryginału względem zapisanego wejścia generowania | Wykonywana |
| Równoważność oryginalnego i przeredagowanego opisu | `NOT_RUN` |
| Spełnienie zakresów i warunków wejściowych | `NOT_RUN` |
| Matematyczna poprawność oczekiwanych wyników | `NOT_RUN` |
| Pokrycie reguł zadania i wykrywanie błędnych rozwiązań | Plan i opinia AI; bez wykonania błędnych rozwiązań |
| Kompilacja i wykonanie wygenerowanego zadania w runnerze | `NOT_RUN` |

`PASSED` oznacza powodzenie konkretnej wykonanej kontroli, `FAILED` wykryty błąd,
a `NOT_RUN` brak wykonania. Kod wyjścia 0 z `verify` nie jest zgodą na publikację.
Eksport odrzuca szkic z `FAILED`, ale dopuszcza `NOT_RUN` i zachowuje `NEEDS_REVIEW`.
Nie ma obecnie osobnego etapu zatwierdzenia, który blokowałby import nieprzejrzanej treści.

## Eksport i integracja z CodeLobby

Dostępne profile:

| Profil | Wynik |
| --- | --- |
| `universal-v1` | Plik `<rewizja>.json` z oryginałem, propozycją AI, testami i aktualnym raportem |
| `codelobby-java-v1` | Katalog rewizji z payloadem zadania i plikami do przeglądu |

```text
export/<rewizja>/
├── create-task.json   # body CreateTaskRequest backendu
├── draft.json         # oryginał, propozycja AI i raport
└── manifest.json      # profil eksportu, fingerprint payloadu i ograniczenia
```

W `create-task.json` osadzone są treści `src/Solution.java`, `tests/PublicTests.java`
i opcjonalnego `tests/HiddenTests.java`, a także konfiguracje `javaPublicTests`
i `javaHiddenTests`. Nie są to osobne pliki na dysku. Szablon `Solution` zawiera
metodę `public static` do uzupełnienia przez uczestnika; nie zawiera rozwiązania.
Testy korzystają z `codelobby.testing.Cases` dostarczanego przez runner.

Obecny profil Java obsługuje:

- metodę z maksymalnie 8 parametrami;
- typy `int`, `long`, `boolean`, `double`, `String` i jednowymiarowe tablice tych typów;
- maksymalnie 50 testów łącznie, w tym przynajmniej jeden publiczny;
- porównanie `EXACT`.

`UNORDERED_ARRAY` jest zachowywane w formacie uniwersalnym, ale odrzucane przez ten
profil backendu. Eksporter nie dostosowuje po cichu reguł porównywania do runnera.
Nie obsługuje stanowych klas, metod `void`/mutujących, list węzłowych, drzew ani
własnych checkerów. Zadanie wymagające innego sposobu oceny wymaga dalszej rozbudowy.

Opis zawiera tekst modelu, przykłady i wyodrębnione constraints. Oryginalny HTML
pozostaje w `draft.json`. Payload odpowiada profilowi `CreateTaskRequest`, a nie
żądaniu wykonania rozwiązania w runnerze. Scraper nie wywołuje `POST /api/tasks`
ani nie zapisuje danych w bazie. Obecny endpoint backendu tworzy zadania `CUSTOM`;
import do katalogu `OFFICIAL` i mapowanie pochodzenia wymagają osobnej obsługi.

Do przeglądu i integracji przekazuj całą paczkę. Zawiera ona także testy ukryte,
więc nie jest paczką przeznaczoną do udostępnienia studentom.

## Ograniczenia i znane błędy

1. **Konwersja matematyki ma ograniczony zakres.** `sup` i `sub` są zachowywane
   jako `^(...)` i `_(...)`, np. `10<sup>4</sup>` daje `10^(4)`. Konwerter
   nie interpretuje dowolnego MathML ani LaTeX; oryginalny HTML pozostaje nadrzędny.
2. **Model może zmienić znaczenie opisu.** Redakcja i generowanie przypadków są
   oddzielone; etap testów nie może nadpisać opisu. Osobna recenzja AI odrzuca
   wykryte rozbieżności i niepewność, ale może się pomylić. Nadal wymagany jest przegląd.
3. **Poprawne pojedyncze testy mogą tworzyć słaby zestaw.** Model przygotowuje plan,
   aplikacja z góry przypisuje cele do testów i wymaga danych dla każdego ID. Odrzuca powtórzone
   wejścia. Recenzent ocenia rzeczywiste pokrycie. Nie jest to wykonanie testów ani
   dowód odrzucania wszystkich błędnych rozwiązań.
4. **Format przykładów źródłowych bywa niejednoznaczny.** Dla wejść będących
   sekwencją wartości JSON aplikacja pomija powtórzone przykłady i przekazuje pozostałe
   do recenzji. Brak nowych przykładów odrzuca generację. Nieznane formaty
   pozostają do oceny recenzenta i człowieka; parser nie zgaduje ich znaczenia.
5. **Brak niezależnej kontroli expected values i wykonania w runnerze.** Wszystkie
   wygenerowane wyniki są propozycją modelu. Kod testów powstaje z tych danych,
   ale ich poprawność semantyczna nie jest przez to potwierdzana.
6. **Ekstrakcja constraints jest heurystyką.** Zakłada typową angielską sekcję;
   brak rozpoznanej sekcji powoduje ostrzeżenie. Pobranie zadania nie oznacza,
   że generowanie i eksport obsłużą jego kontrakt.

W tej wersji nie ma generatora danych testowych opartego na rozwiązaniu referencyjnym.
`TestDataProvider` pozostawia możliwość dodania innego źródła w przyszłości;
jedyna produkcyjna implementacja korzysta z testów zaproponowanych przez AI.

Starsze snapshoty z błędnym `104` można poprawić, uruchamiając ponownie `fetch`
dla tego samego sluga i katalogu, bez `--refresh`. Normalizacja zostanie wykonana
z zachowanego raw bez wywołania LeetCode. Zmiana tekstu zmienia fingerprint wejścia
AI; stare szkice i eksporty pozostają niezmienione i trzeba je wygenerować ponownie.

## Rozwiązywanie problemów

| Objaw | Co sprawdzić |
| --- | --- |
| Brak lub zbyt stara Java | `java -version`, `mvn -version` i konfiguracja `JAVA_HOME`; wymagane JDK 21+ |
| `Set GEMINI_API_KEY` | Zmienna musi być dostępna w środowisku procesu Java; `.env` nie jest ładowany |
| HTTP 429/503 z Gemini | Pełny komunikat dostawcy oraz `check-gemini`; program nie przełącza modelu automatycznie |
| Brak połączenia z Ollama | Działanie serwera i adres `http://127.0.0.1:11434/api/version` |
| Model Ollama nie został znaleziony | Nazwa z `ollama ls` i wynik `ollama pull` |
| Odrzucony `--thinking-level` przy Ollama | Użyj `--thinking-level default`, również gdy poziom był ustawiony w środowisku |
| Przekroczony czas żądania | Działanie modelu, CPU/GPU i `--request-timeout-seconds`, maksymalnie 1800 |
| Odpowiedź niepełna lub niezgodna ze strukturą | Limit wyjścia, zgodność modelu i komunikat błędu; nie traktuj jej jako szkicu |
| `Reused:` po ponowieniu | Odczytano cache; nowy katalog wyjściowy pozwala wykonać osobną próbę |
| Katalog eksportu już istnieje | Wybierz inny katalog docelowy |
| Eksport odrzuca `UNORDERED_ARRAY` | Zachowaj `universal-v1` albo rozbuduj profil integracji bez zmiany semantyki zadania |

## Architektura i dalszy rozwój

```text
src/main/java/pl/codelobby/scraper/
├── ai/           # kontrakt AI, rejestr oraz adaptery Gemini i Ollama
├── app/          # przebieg pobierania i generowania
├── export/       # profile eksportu i tworzenie plików Java
├── http/         # transport HTTP i diagnostyka
├── io/           # zapis JSON oraz fingerprinty
├── model/        # wspólne modele danych
├── source/       # kontrakt źródła i adapter LeetCode
└── validation/   # kontrole szkicu i ich składanie
```

Źródła, modele i eksportery są oddzielone interfejsami. Zależności są przekazywane
przez konstruktory. Backend AI implementuje `AiBackendProvider` i rejestruje się
przez Java SPI w `META-INF/services/pl.codelobby.scraper.ai.AiBackendProvider`.
Weryfikatory składa `CompositeProblemVerifier`. Playwright i SDK dostawców AI
nie są zależnościami tej wersji.

Dokumentacja:

- [Etapy generowania i interpretacja recenzji AI](docs/AI_QUALITY.md)
- [Architektura, wzorce i dodawanie adapterów](docs/ARCHITECTURE.md)
- [Format danych i kontrakt integracyjny](docs/DATA_FORMAT.md)
- [Schemat Problem](schema/problem.schema.json)
- [Schemat ProblemDraft](schema/draft.schema.json)


