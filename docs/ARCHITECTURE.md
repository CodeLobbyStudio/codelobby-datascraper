# Architektura i uzasadnienie wzorców

## Cel

Oddzielamy zmienne protokoły źródeł, generowanie przez model i format docelowy.
Pierwsza wersja pozostaje jednym procesem CLI i jednym modułem Maven. Nie dodajemy
frameworka DI, mikroserwisów, osobnych procesów pluginów ani wspólnej bazy. Backend AI jest rejestrowany przez Java SPI na classpath.

```mermaid
flowchart LR
    S[ProblemSource] --> F[FetchService]
    N[ProblemNormalizer] --> F
    F --> P[Problem JSON]
    P --> D[DraftService]
    E[ProblemEnricher] --> D
    V[ProblemVerifier] --> D
    D --> R[ProblemDraft JSON]
    R --> X[ProblemExporter]
    X --> U[Universal / CodeLobby]
```

To uproszczony diagram blokowy (flowchart) zapisany w Mermaid, czytany od lewej
do prawej. Pokazuje główny przepływ danych i zależności serwisów od adapterów.
Dla czytelności pomija wybór backendu przez `BackendRegistry` i `AiBackendProvider`,
punkt rozszerzenia `TestDataProvider` oraz diagnostykę `check-gemini`.
Te elementy opisano w dalszej części dokumentu.

`Main` jest miejscem składania aplikacji (composition root). Serwisy otrzymują
zależności przez konstruktory. Implementacje nie odczytują samodzielnie zmiennych
środowiskowych; klucz jest dostarczany adapterowi w CLI.

## Zastosowane wzorce

| Wzorzec / zasada | Gdzie | Dlaczego |
| --- | --- | --- |
| Strategy | `ProblemSource`, `ProblemNormalizer`, `ProblemEnricher`, `ProblemExporter` | Każdy zmienny etap ma własny kontrakt. Nowe źródło lub profil nie wymaga modyfikowania etapów sąsiednich. |
| Adapter / Ports and Adapters | `LeetCodeSource`, `LeetCodeNormalizer`, `GeminiProblemEnricher / OllamaProblemEnricher`, `CodeLobbyJavaExporter` | GraphQL, Gemini Interactions, Ollama i DTO backendu są tłumaczone na model aplikacji. Ich szczegóły nie trafiają do serwisów procesu. |
| Dependency Injection przez konstruktor | `FetchService`, `DraftService`, adaptery | Pozwala wstrzyknąć lokalny transport, kontrolowany zegar i fikcyjny model. Testy nie potrzebują kont ani płatnych wywołań. |
| Composite | `CompositeProblemVerifier` | Niezależne weryfikatory składają raport. Można dopisać wykonanie referencyjne lub recenzję semantyczną bez rozbudowania jednej klasy o wszystkie odpowiedzialności. |
| Application Service / Pipeline | `PipelineService`, `FetchService`, `DraftService` | Ustala kolejność etapów, zapis i obsługę błędów; nie zna struktury GraphQL ani payloadu Runnera. |
| Registry / Factory i Java SPI | `SourceRegistry`, `ProblemSourceProvider`, `ExporterRegistry` | Wspólny wybór źródła i formatu dla poleceń ręcznych oraz `run`; dostawca źródła tworzy zgodną parę adaptera i normalizatora. |
| DTO / Value Object | rekordy `Problem`, `ProblemDraft`, `ValidationReport` | Jawny, wersjonowany model danych zamiast przekazywania map i surowych drzew JSON przez całą aplikację. Listy i mapy są kopiowane na granicy konstrukcji. |

To nie są wzorce dodane dla liczby klas. Interfejsy pokrywają konkretne osie
zmian omawiane dla projektu. Dla pojedynczego parsera typów czy zapisu JSON nie ma
zbędnego interfejsu. Wybór dostawcy AI obsługuje `BackendRegistry`, a konfigurację konkretnego klienta
wykonuje `AiBackendProvider`. Rejestracja przez Java SPI pozwala dodać dostawcę
bez kolejnego warunku w CLI. Pozostałe zależności składa `Main`.

## Zachowanie znaczenia zadania

Oryginalny `Problem` zawiera całą treść i kontrakt. Odpowiedź AI nie ma pola
`contract` ani statusu weryfikacji. Schemat żądania jest budowany na podstawie
typów i nazw parametrów; model zwraca nazwane argumenty, a adapter układa je
w kolejności sygnatury. Eksporter dołącza `contract.constraintsText` wyodrębnione
z odpowiedzi źródłowej podczas normalizacji.

`HtmlText` tworzy obie projekcje tekstowe z kopii DOM. Potęgi i indeksy zapisuje
jako `^(...)` i `_(...)`, rozdziela bloki i zachowuje wcięcia kodu. Pełny
`statementHtml` pozostaje niezmieniony. To konwersja ograniczonego podzbioru HTML,
nie pełny renderer matematyki, dlatego nadal należy porównywać wynik z oryginałem.

`RewriteCodec` przekazuje modelowi pełny `statementHtml`, kontrakt, tytuł,
trudność, tagi i wejścia przykładów oraz wymagania generowania. `statementText`
służy do przeglądu i nie jest wysyłany w obecnym żądaniu do modelu.

`BasicProblemVerifier` porównuje fingerprint oryginału z wejściem generowania.
Hash wykrywa przypadkową zmianę, nie jest podpisem kryptograficznym ani dowodem
równoważności nowego opisu. Model może w tekście zmienić regułę, mimo że kontrakt
w JSON pozostał taki sam. To celowo niewykonana kontrola `statementEquivalence`.

Typy wartości są sprawdzane, ale zakresy, gwarancje istnienia/jednoznaczności
rozwiązania i oczekiwane wyniki nie są obliczane. W szczególności model nie może
uznać swoich testów za wykonane. `NEEDS_REVIEW` nie zmienia się automatycznie
na `READY`, a edycja tego statusu jest odrzucana w tej wersji.

## Zapis i odtwarzanie

- Odpowiedź źródłowa jest zapisywana przed normalizacją.
- Każdy plik JSON jest zapisywany przez plik tymczasowy i podmianę.
- Cache raw umożliwia wznowienie po awarii pojedynczego zadania.
- Fingerprint generowania obejmuje zserializowany oryginał, prompt oraz opcje,
  w tym model, liczbę testów, język, locale i limit wyjścia. Obejmuje również
  publiczną tożsamość backendu: protokół, endpoint i ustawienia, oraz wersję źródła testów.
  Klucze API nigdy nie trafiają do fingerprintu.
- Cache szkicu pozwala nie powtarzać poprawnie zapisanej generacji.
  Awaria po wywołaniu API, lecz przed zapisem szkicu, może wymagać ponownego
  wywołania. Zmiana klucza nie unieważnia poprawnego cache; hit nie wymaga działającego API.
  Nie deklarujemy semantyki exactly-once ani pełnej transakcyjności
  wobec dostawcy API.
- Eksport backendu najpierw powstaje w katalogu roboczym, potem jest przenoszony
  jako cała paczka. Istniejąca rewizja nie jest nadpisywana.
- Raw cache jest lokalnym źródłem do wznowienia; nie jest współbieżną bazą.
  Nie uruchamiaj dwóch procesów zapisujących jednocześnie do tego samego katalogu.

Przy ponownym eksporcie weryfikator wylicza raport od nowa, zamiast ufać statusom
z pliku. Zmiana formatu backendu wymaga nowego eksportera, a zmiana semantyki
oceniania może wymagać ponownej weryfikacji zadania.

## Jak dodać źródło

1. Zaimplementuj `ProblemSource` i źródłowy `ProblemNormalizer`.
2. Zmapuj typy i pochodzenie na `Problem`; dane nieobsługiwane oznacz jawnie.
3. Zaimplementuj `ProblemSourceProvider`, w tym rozpoznawanie URL i referencji,
   i zarejestruj klasę w `META-INF/services/pl.codelobby.scraper.source.ProblemSourceProvider`.
4. Dodaj fixture i testy paginacji, błędów oraz mapowania.

Adapter może używać REST, GraphQL, parsera HTML albo Playwright. Aplikacja
nie musi wiedzieć, czy źródło uruchamia przeglądarkę.

## Jak zmienić lub dodać backend AI

`--backend gemini` wybiera domyślnie Hydrogen, a `--backend ollama` lokalny Qwen3.
`--model` zmienia model w obrębie wybranego protokołu. Nie ma niejawnego fallbacku.

1. Zaimplementuj `ProblemEnricher` dla protokołu dostawcy. Użyj `RewriteSchema`
   i `RewriteCodec`, aby zachować ten sam kontrakt wejścia i odpowiedzi.
2. Zaimplementuj `AiBackendProvider`: podaj ID, model domyślny i metodę `configure`.
3. Zwróć `BackendIdentity` z wersją protokołu, endpointem i wszystkimi ustawieniami
   wpływającymi na wynik. Nie umieszczaj w niej sekretów. Tożsamość uczestniczy w cache.
4. Zarejestruj klasę w
   `src/main/resources/META-INF/services/pl.codelobby.scraper.ai.AiBackendProvider`.
5. Dodaj testy protokołu na atrapach transportu. `backends` oraz `generate`
   automatycznie zobaczą dostawcę. Shade scala wpisy SPI w uruchamialnym JAR-ze.

Fabryka dostaje transport, obsługę JSON i funkcję odczytu środowiska przez DI.
Adapter sprawdza wymagane dane uwierzytelniające dopiero przed realnym wywołaniem,
a nie przy odczycie cache. Błąd jednego backendu nie powoduje kontaktu z innym.

Wzorce: **Strategy** dla wybranej implementacji, **Adapter** dla zewnętrznego API,
**Registry/Factory** dla tworzenia klienta oraz standardowy **Service Provider
Interface** dla rejestracji. Nie ma zależności serwisu aplikacyjnego od Gemini.

`GeminiClient` współdzieli uwierzytelnianie, endpoint i parsowanie odpowiedzi
między adapterem generowania a `GeminiConnectionCheck`. Polecenie `check-gemini`
jest diagnostyką konkretnego protokołu, poza pipeline'em zadań. Wykonuje jedno
małe żądanie tekstowe lub z prostym JSON Schema. Jawna opcja porównania `v1`
z `v1beta` nie zmienia konfiguracji generatora ani cache.

`HttpApiException` udostępnia status HTTP i ograniczony komunikat z wybranych
pól błędu. Maskuje nagłówki uwierzytelniające i usuwa znaki sterujące; nie
udostępnia surowego body ani dodatkowych pól odpowiedzi. Jest to diagnostyka,
nie polityka retry. Każdy etap generowania nadal wykonuje jedną próbę HTTP.

### Źródła testów — punkt rozszerzenia

`DraftService` otrzymuje `TestDataProvider`. Obecna implementacja
`AiProposedTestDataProvider` zachowuje przypadki zaproponowane przez model,
bez obliczania expected values. Inne implementacje nie są dostarczone ani
rejestrowane. Nie ma wiarygodnego rozwiązania referencyjnego, więc nie dodajemy
opartego na nim generatora.

W przyszłości można wstrzyknąć inne źródło przypadków. Musi mieć własne
`cacheIdentity()` obejmujące wersję i parametry, aby dawne szkice nie były
przypadkowo używane dla nowego sposobu przygotowania testów. Rezultat nadal
przechodzi przez ten sam weryfikator i eksporter.

## Jak dodać weryfikację później

Zaimplementuj `ProblemVerifier`, zdefiniuj nazwę i wynik kontroli, a następnie
zarejestruj go w `CompositeProblemVerifier` w `Main`. Rzeczywisty wynik zastępuje
placeholder `NOT_RUN` o tej samej nazwie, niezależnie od kolejności rejestracji.
Nie wymaga to zmiany BasicProblemVerifier. Dwie implementacje deklarujące
wykonanie tej samej kontroli są błędem konfiguracji, aby wynik jednej nie ukrył
niepowodzenia drugiej. Rozdziel takie kontrole na osobne nazwy.

Zalecane kolejne kontrole:

1. Przegląd zgodności oryginału i nowego opisu.
2. Walidator dopuszczalności wejść.
3. Zaufane rozwiązanie referencyjne i wyliczanie wyników w piaskownicy.
4. Porównanie z brute force na małych danych.
5. Testowanie zestawu na celowo błędnych rozwiązaniach.
6. Kompilacja i wykonanie całej paczki w aktualnym runnerze.

Weryfikacja semantyczna przez drugi model jest dodatkową opinią, nie dowodem.
Wygenerowanego kodu nie wolno wykonywać w procesie mającym klucz API.

## Jak zmienić format CodeLobby

Zaimplementuj nowy `ProblemExporter`, np. `codelobby-java-v2`, i zarejestruj go
w `ExporterRegistry.standard`. Nie zmieniaj historycznego znaczenia `v1`.
Eksporter powinien jawnie odrzucać nieobsługiwane typy i sposoby porównania.
Nie może zmieniać kolejności wyników ani ograniczeń tylko po to, aby paczka
przeszła ocenę w obecnym runnerze.

Szablony Java powstają z typowanych wartości i zweryfikowanych identyfikatorów,
nie przez interpolowanie dowolnego kodu dostarczonego przez model. `String[]`
jest przekazywane jako jeden argument do API varargs. Typy i kod porównywania
pozostają zależne od możliwości runnera.

## Ograniczenia pierwszej wersji

Nie ma automatycznego importu katalogu, recenzenta semantycznego, rozwiązania
referencyjnego, przeglądarki, systemu rozproszonych zadań, tłumaczenia typów obiektowych
ani generowania testów dla wszystkich języków. Nie są również zapisywane wszystkie
nieprawidłowe odpowiedzi dostawcy AI: odmowy nie są zapisywane, a błędy HTTP
pokazują tylko ograniczone, oczyszczone pola diagnostyczne bez surowego body.
`generation-requests` pozwala zidentyfikować żądanie do ponowienia.

## Wieloetapowe generowanie AI

`StructuredModel` jest portem pojedynczej odpowiedzi według schematu. Adaptery
Gemini i Ollama implementują go obok zachowanego bezpośredniego `ProblemEnricher`.
Fabryki produkcyjne składają klienta z `StagedProblemEnricher`: redakcja, plan
pokrycia, przypadki, recenzja. Logika etapów jest wspólna dla dostawców.

To Pipeline z małymi kontraktami etapów oraz Adapter dla protokołów. Dopiero
aplikacja, a nie model, łączy opis z przypadkami i podejmuje decyzję o odrzuceniu.
`FAIL`, `UNCERTAIN` lub brak celu pokrycia nie tworzą zaakceptowanego szkicu.
Aplikacja wybiera nowe, różne przykłady spośród kandydatur i pomija kopie wejść
źródłowych; brak nowych przykładów odrzuca generację. Recenzent ocenia wybrany
zestaw oraz wszystkie testy. Model nie nadaje statusu gotowości do publikacji.

`ProblemEnricher.cacheIdentity` obejmuje dla tego przebiegu wersję, prompty i schematy.
`DraftService` zapisuje osobne próby po UUID, a `GenerationRejectedException`
przenosi audyt ukończonych etapów. API key nie należy do żadnego z tych obiektów.
Generator oparty na rozwiązaniu referencyjnym pozostaje niezrealizowany.

`StagedProblemEnricher` może jednorazowo wstawić do sekwencji etapów `test-repair`
i ponowny `review`. Warunkiem jest negatywna lub niepewna ocena testów/pokrycia
przy pozytywnych ocenach pozostałych części. Osobny schemat poprawki dopuszcza
wyłącznie testy, a aplikacja odtwarza zachowane przykłady i przypisania. Obie
odpowiedzi i recenzje pozostają w audycie. Druga recenzja nie dostaje pierwszej
opinii. Limit korekty jest jawny, bierze udział w cache i nie uruchamia pętli do
uzyskania pozytywnego werdyktu. Szczegóły opisuje [AI_QUALITY.md](AI_QUALITY.md).

## Polecenie pełnego przebiegu

`RunCommand` składa zależności, rozwiązuje `PipelineConfiguration` i przekazuje je
do `PipelineService`. Ta usługa wykonuje pobranie, kontrolę zgodności, generację,
weryfikację i eksport. CLI i przetwarzanie partii korzystają z jednej
implementacji. Callback etapów pozwala CLI wypisać postęp bez zależności serwisu
od terminala. Konfigurację i obsługę raportów opisuje [README](../README.md).

Wstępna kontrola formatu jest metodą strategii eksportera. Nie duplikujemy ograniczeń
CodeLobby w CLI. Reguły oceniania eksportera są dołączane do promptów i uczestniczą
w fingerprintach. Pipeline korzysta z tego samego kompozytu weryfikatorów co
dotychczasowe polecenia; dodanie kontroli w composition root obejmie także `run`.

`JavaEvaluationCompatibility` zachowawczo odrzuca jawne angielskie reguły oceniania,
których runner porównujący wyłącznie wynik nie potrafi wyrazić: sekcje Custom Judge
i zezwolenie na dowolną kolejność odpowiedzi. Kontrola jest wspólna dla preflight
oraz samodzielnego eksportu. Nie wybiera arbitralnej poprawnej kolejności ani nie
zamienia wymaganej mutacji argumentu na samo liczenie elementów. Nie zastępuje
pełnej analizy semantyki: inne sformułowania lub języki mogą pozostać nierozpoznane.

## Przetwarzanie partii

`BatchCommand` jest osobnym adapterem CLI. `PipelineOptions` to wspólny mixin
opcji `run` i `batch`, a rozstrzyganie konfiguracji nadal należy do
`PipelineConfiguration`. Metoda snapshot zapisuje komplet niesekretnych ustawień,
aby wznowienie nie zależało od zmienionych wartości domyślnych.

`BatchService` jest koordynatorem korzystającym z `ProblemSource.discover` i
`PipelineService`, zamiast wywoływać procesy CLI lub kopiować logikę generacji.
Strategie źródła, backendu i eksportera pozostają wymienne. `BatchFailurePolicy`
oddziela politykę pomijania kandydata od awarii infrastruktury. Pipeline zachowuje
typowane przyczyny błędów pobierania; nie trzeba klasyfikować tekstu komunikatów.

Niemutowalny `BatchPlan` jest specyfikacją zadania, a `BatchReport` punktem
kontrolnym zapisanym przez istniejący atomowy `JsonFiles.write`. Zapis przed próbą
zapewnia ograniczenie budżetu także po awarii. Osobne katalogi prób zachowują audyt.
Wznowienie odzyskuje ukończony pipeline albo zaczyna przerwane zadanie od nowa;
nie wznawia pojedynczego żądania AI. `ExportFingerprint` sprawdza integralność
ukończonych eksportów, a blokada plikowa wyklucza dwóch koordynatorów dla tego
samego katalogu. Nie jest to dowód semantycznej poprawności danych.
