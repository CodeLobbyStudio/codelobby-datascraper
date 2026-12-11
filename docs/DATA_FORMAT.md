# Format danych i integracja

## Snapshot `Problem` — `schemaVersion: 1.0`

Schemat: `schema/problem.schema.json`.

- `id`: klucz z przestrzenią dostawcy, np. `leetcode-1`. Nie jest ID rekordu bazy.
- `provenance`: identyfikatory źródła, URL, czas UTC i hash odpowiedzi zadania.
- `statementHtml`: zachowany oryginał. Nie wyświetlaj bez sanitizacji HTML.
- `statementText`: tekstowa reprezentacja do przeglądu; nie zastępuje oryginału i nie jest wysyłana w obecnym żądaniu do modelu.
- `contract`: rodzaj zadania, sygnatura, constraints i oryginalne metadane.
- `starterCode`: oryginalne szablony startowe, nie rozwiązania.
- `exampleInputsRaw`: źródłowy format przykładów, bez obietnicy gotowych expected values.

`constraintsText` jest tekstem wyodrębnionym heurystycznie z sekcji ograniczeń,
nie wykonywalnym językiem warunków. Wspólny konwerter `HtmlText` zachowuje
potęgi jako `^(...)`, a indeksy jako `_(...)`, np. `10<sup>4</sup>` daje
`10^(4)`, a `a<sub>i+1</sub>` daje `a_(i+1)`. Oddziela bloki i elementy list
oraz zachowuje wcięcia kodu. Nie jest pełnym rendererem MathML ani LaTeX.
Ograniczenia w znormalizowanym JSON-ie i eksporcie nadal należy porównać
z zachowanym `statementHtml`, który pozostaje niezmieniony.
Pełne wymagania mogą występować również poza sekcją constraints. API może nie
udostępniać wszystkich informacji potrzebnych do samodzielnego oceniania.

Obecny `RewriteCodec` przekazuje modelowi tytuł, trudność, tagi, pełny
`statementHtml`, `contract` i `exampleInputsRaw` oraz wymagania generowania.
Kontrakt zawiera również wyodrębnione `constraintsText`. Szablony `starterCode` i metadane pochodzenia pozostają
w snapshocie, ale nie są częścią tego wejścia do AI.

Typy obsługiwane przez generowanie: `integer`/`int`, `long`, `boolean`, `double`,
`string`/`String` oraz tablice tych typów. Wielowymiarowe tablice mogą wystąpić
w modelu/generowaniu, lecz obecny profil runnera ich nie eksportuje. Inne typy
zachowujemy w snapshocie, ale generowanie kończy się czytelnym błędem przed API.

## Szkic `ProblemDraft` — `schemaVersion: 1.0`

Schemat: `schema/draft.schema.json`.

| Pole | Znaczenie |
| --- | --- |
| `revisionId` | Własny identyfikator rewizji opracowania |
| `original` | Pełny niezmieniony snapshot wejściowy |
| `rewrite` | Nowy tytuł, opis, przykłady i testy |
| `generation` | Rzeczywisty dostawca (`gemini`/`ollama`), model, prompt, fingerprint wejścia, czas, liczba testów i zużycie tokenów |
| `validation` | Faktycznie wykonane kontrole, statusy i ostrzeżenia |
| `reviewStatus` | W tej wersji wyłącznie `NEEDS_REVIEW` |

Każdy przykład ma uporządkowaną listę argumentów, wynik i objaśnienie.
Każdy test ma dodatkowo unikalne ID, widoczność `PUBLIC`/`HIDDEN`, politykę
porównania `EXACT`/`UNORDERED_ARRAY` i opis celu. `UNORDERED_ARRAY` nie określa
wszystkich możliwych checkerów: zadania z inną relacją poprawności wymagają rozbudowy
modelu, a nie wymuszenia `EXACT`.

Szczegóły protokołu, endpointu i ustawień rozumowania są zapisane bez sekretów
w `generation-requests/<revisionId>.json`. Fingerprint cache obejmuje je oraz
wersję `TestDataProvider` oraz kontrakt generatora obejmujący prompty etapów i schematy.
Format szkicu pozostaje 1.0; wcześniejsze pliki
z dostawcą `openai` nadal można odczytać. Wartość `provider` jest identyfikatorem,
a nie zamkniętym enumem.

Argumenty i oczekiwane wyniki są zapisane jako wartości JSON, co pozwala
w przyszłości przygotować warianty kodu testów dla różnych języków na podstawie
tych samych danych. Obecnie `generate` akceptuje wyłącznie `JAVA`, a jedynym
eksporterem tworzącym kod testów jest `codelobby-java-v1`. `universal-v1`
zachowuje wspólny JSON. Obsługa kolejnych języków wymaga dalszej implementacji.
Przyszłe rozwiązania referencyjne powinny być przechowywane oddzielnie i nie
trafiać do odpowiedzi uczestnika.

Schematy JSON służą zespołowi do walidacji wymiany. Aplikacja używa ścisłej
deserializacji i własnych kontroli biznesowych, a nie pełnego silnika JSON Schema.
Schemat odpowiedzi modelu jest osobny i dynamiczny — uwzględnia konkretną sygnaturę
oraz ograniczony podzbiór JSON Schema wspierany przez dostawcę AI.
Przy walidacji zewnętrznej zarejestruj oba pliki lokalnie według ich `$id`;
adresy `codelobby.example` są identyfikatorami, nie opublikowanym hostingiem.

## Statusy

`PASSED`: konkretna kontrola została wykonana i nie wykryła problemu.
`FAILED`: wykonana kontrola wykryła problem.
`NOT_RUN`: brak wyniku — nie oznacza poprawności.

Brak `FAILED` nie wystarcza do publikacji. Kontrole semantyczne w tej wersji pozostają
`NOT_RUN`, a poprawne technicznie szkice nadal wymagają przeglądu.

## Paczka `codelobby-java-v1`

`create-task.json` odwzorowuje `CreateTaskRequest` backendu. Zawiera tytuł,
opis, trudność i wariant języka z plikami oraz konfiguracją publicznych/ukrytych
testów. Nie zawiera danych wykonania (`requestId`, `submissionFiles`, kluczy
wewnętrznych) ani pól, których aktualne DTO backendu nie obsługuje.

`manifest.json` wskazuje profil, stan przeglądu, hash payloadu i powiązany szkic.
Hash jest SHA-256 kompaktowej serializacji obiektu z posortowanymi wpisami map,
nie bajtów ładnie sformatowanego pliku. `draft.json` zachowuje tagi i pochodzenie,
które importer backendu powinien zmapować osobno. Paczka zawiera testy ukryte:
przekazuj ją zespołowi backendu, nie jako materiał do pobrania przez studentów.

Importer wspólnego katalogu powinien:

1. Rozpoznać wersję formatu i odczytać statusy kontroli.
2. Wymagać ustalonego procesu przeglądu przed udostępnieniem zadania.
3. Rozpoznawać źródło po `(provider, sourceId)` i osobno zapisywać rewizje.
4. Przypisać lokalnego autora/opiekuna katalogu oraz typ `OFFICIAL`.
5. Zapisać pliki, konfiguracje, tagi i pochodzenie w jednej transakcji.
6. Zachować niezmienione snapshoty użyte już w lobby.

Ten importer nie jest częścią scrapera. Zmiana kontraktu backendu powinna
skutkować nowym profilem eksportu oraz testem integracyjnym wspólnym z zespołem.

## Audyt etapów AI

Nowe `ai-responses` i `ai-attempts` zawierają obiekt `pipelineVersion: quality-v2`
z listą `stages`. Każdy etap ma nazwę, żądanie bez nagłówków oraz otrzymaną odpowiedź.
Etapy to `editorial`, `coverage`, `cases` i `review`. Plan pokrycia, programowe `testAssignments` i rozwinięte przypisania
`coverageIds` pozostają w audycie; nie zmieniają DTO CodeLobby ani neutralnych testów.
Audyt zawiera `testAssignmentPolicy: mandatory-once-plus-extra-v1`. Każdy cel ma
jedno obowiązkowe przypisanie, a dodatkowe testy mają puste `coverageIds` i inne
unikalne wejścia. Pusty wpis nie jest deklaracją pokrycia. Starsze audyty zachowują
poprzednie przypisania i nie są przepisywane podczas analizy.

`exampleSelectionPolicy: novel-inputs-v1` identyfikuje dobór przykładów do opisu.
Etap `cases` zawiera `exampleSelection` z liczbami kandydatur i wybranych przykładów
oraz listą pominięć (`index` od zera, `reason`: `SOURCE_INPUT` albo
`DUPLICATE_GENERATED_INPUT`). Surowa odpowiedź zawiera wszystkie kandydatury;
żądanie `review` i końcowy szkic zawierają wybrane przykłady. Nie zmieniamy ich
wejść, wyników ani wyjaśnień. Brak nowych przykładów odrzuca generację.

Przy włączonej korekcie `cases` audyt może mieć dwa wpisy tego etapu z numerem
`attempt`. Pierwszy zapisuje `REJECTED_FOR_REPAIR`, kod błędu i odpowiedź; drugie
żądanie zawiera `caseRepair` z błędem i poprzednią kandydaturą. Dalsza walidacja
i recenzja dotyczą nowej odpowiedzi. Pole `caseRepairAttempts` opisuje limit 0 lub 1.

Przy korekcie po recenzji lista zawiera dodatkowy `test-repair` oraz drugi `review`.
Pierwszy `review` ma status `REJECTED_FOR_TEST_REPAIR`; jego opinia trafia do
`testRepairFeedback` w żądaniu poprawki. Odpowiedź poprawki zawiera wyłącznie testy.
Drugi `review` ma `attempt: 2` i otrzymuje poprawione testy bez wcześniejszej opinii.
`reviewRepairAttempts` określa limit 0 lub 1, a `reviewRepairsUsed` jego wykorzystanie.
`reviewOpinion` zawiera ostatnią opinię; obie surowe odpowiedzi pozostają w audycie.

`reviewOpinion` zawiera oceny modelu, a nie wyniki wykonania kodu. Status audytu
`ACCEPTED_FOR_HUMAN_REVIEW` nie zmienia `reviewStatus` szkicu z `NEEDS_REVIEW`.
Po odrzuceniu nie ma szkicu w `drafts/`; raport `.generation.json` wskazuje audyt próby.
Starsze pliki odpowiedzi dostawców i szkice nadal można przeglądać, weryfikować
strukturalnie i eksportować. Nowe `generate` nie używa starego klucza cache.

Audyt zawiera `caseDataPolicy: bounded-inline-v1`, a kontekst etapów `caseDataLimits`.
To ograniczenia jawnych literałów dla modelu, nie zmiana oryginalnego kontraktu.
Etap z odebraną, ale odrzuconą odpowiedzią Ollamy ma `status: PROVIDER_RESPONSE_REJECTED`,
`errorCode` oraz `response` zawierające oryginalny JSON odpowiedzi. Kod `OUTPUT_LIMIT`
oznacza zgłoszony limit wyjścia; inne kody rozróżniają niepełną odpowiedź, brak tekstu,
wywołania narzędzi, błędny kształt i jawny błąd usługi. Nie zapisuje się nagłówków
żądań ani kluczy API. Publiczne formaty szkicu i CodeLobby pozostają bez zmian.

## Punkt kontrolny batcha

`batch-report.json`, wersja `1.0`, zapisuje plan (źródło, cel eksportu, liczbę
eksportów, budżet prób, filtry, pełną konfigurację, tożsamość backendu i instrukcje),
hash planu, uporządkowane referencje i historię prób. Plan nie zawiera kluczy API.
`status` opisuje przebieg całego batcha, a `attempts[].result` wynik konkretnego
uruchomienia pipeline. `exportPath` jest względne wobec katalogu batcha;
`exportSha256` obejmuje cały katalog paczki lub pojedynczy eksport universal-v1.

Raport jest indeksem i punktem wznowienia, nie nowym formatem zadania. Eksporty
zachowują dotychczasowy format `create-task.json` oraz neutralne szkice i manifesty.
Nie należy ręcznie edytować planu ani historii w celu ponawiania lub zwiększania
budżetu. Zmiana ukończonej paczki powoduje odrzucenie wznowienia, aby zmienione dane
nie były automatycznie liczone jako ten sam gotowy eksport. Korektę do importu
można przygotować w osobnej kopii paczki.
