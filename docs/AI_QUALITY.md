# Generowanie i kontrola propozycji AI

## Zakres

Nowy `generate` wykonuje do czterech żądań do jednego, jawnie wybranego backendu.
Nie przełącza modelu, nie ponawia wywołań i nie uruchamia wygenerowanego kodu.
Limit tokenów i timeout są stosowane oddzielnie do każdego etapu.

`run` może wykonać jedno dodatkowe żądanie etapu `cases` po wykryciu powtórzonych
wejść testowych lub braku nowych przykładów po selekcji. Limit wynosi 0 albo 1,
domyślnie 1 w `run` i 0 w ręcznym `generate`. Opis, plan i przypisania nie są
generowane ponownie. Model otrzymuje `caseRepair` z przyczyną, szczegółami
i poprzednią kandydaturą. Wszystkie wartości ponownie przechodzą walidację, a potem
recenzję. Ten mechanizm nie ponawia błędów transportu ani dowolnego JSON-a.
Każda odpowiedź pozostaje w audycie z numerem `attempt`; pierwsza może mieć status
`REJECTED_FOR_REPAIR`. Limit korekty uczestniczy w tożsamości cache.

Niezależny limit `reviewRepairAttempts` pozwala w `run` domyślnie na jedną korektę
testów po pierwszej recenzji i jedną ponowną recenzję. Ręczne `generate` zachowuje
limit 0. Korekta jest dostępna przy `FAIL`/`UNCERTAIN` dla `testConsistency` lub
`coverageAdequate`, gdy pozostałe cztery kontrole mają `PASS`. Nie służy do poprawy
odrzuconego opisu, ograniczeń ani przykładów.

Etap `test-repair` otrzymuje `testRepairFeedback` z ocenami i uwagami recenzenta,
oryginał oraz poprzednie testy. Jego schemat dopuszcza wyłącznie obiekt `tests`.
Aplikacja zachowuje tytuł, opis, przykłady, plan oraz przypisania i sprawdza poprawkę
tymi samymi regułami co początkowe przypadki. Błąd poprawki odrzuca generację bez
kolejnego retry. Druga recenzja otrzymuje poprawionego kandydata bez pierwszej
opinii; ponowne `FAIL` lub `UNCERTAIN` odrzuca generację.

Pierwsza recenzja jest zapisana jako `REJECTED_FOR_TEST_REPAIR`; druga ma
`attempt: 2`. `reviewOpinion` opisuje ostatnią recenzję, a wcześniejsza pozostaje
w `stages`. `reviewRepairsUsed` zlicza wykorzystaną korektę. W połączeniu z korektą
strukturalną proces wykonuje najwyżej siedem żądań AI. Limity są niezależne, zapisane
w audycie i uwzględnione w cache. Nie dodano przełączania modeli ani rozwiązania
referencyjnego; recenzja pozostaje opinią AI.

1. **Editorial** zwraca tylko tytuł i opis z zachowaniem specyfikacji.
2. **Coverage** planuje reguły i prawdopodobne błędy, które mają sprawdzać testy.
3. **Cases** tworzy nowe przykłady i dane dla każdego obowiązkowego testu. Aplikacja
   wcześniej przydziela identyfikatory, widoczność i cele; każdy cel ma przynajmniej
   jedno przypisanie. Model zwraca obiekt testów po stałych ID, bez własnych etykiet.
4. **Review** otrzymuje oryginał i kandydaturę jako dane w nowym żądaniu. Ocenia
   zgodność opisu, ograniczeń, przykładów, testów, pokrycia i nowości przykładów.

Aplikacja łączy opis z przypadkami. Schemat etapu Cases nie ma pól tytułu ani opisu,
więc ten etap nie może ich nadpisać. Plan jest propozycją AI. Przypisanie
`coverageIds` jest obowiązkiem nadanym przez aplikację, a nie dowodem pokrycia.
Recenzja osobno sprawdza, czy dane wejściowe faktycznie realizują przypisany cel.

## Odrzucenie

Każda ocena recenzenta musi być `PASS`, a lista problemów pusta. `FAIL`, `UNCERTAIN`,
brak wymaganych pól, niepoprawne typy, niepokryty cel, błędna liczba testów lub
powtórzone wejścia testowe zatrzymują generację. Przykłady prezentowane w opisie
są wybierane spośród kandydatur modelu: aplikacja pomija źródłowe wejścia i kolejne
powtórzenia tej samej kandydatury. Wartości, wyniki i wyjaśnienia zachowanych
przykładów nie są modyfikowane. Brak choć jednego nowego przykładu odrzuca próbę.
Porównanie ze źródłem działa, jeśli `exampleInputsRaw` da się odczytać jako sekwencję
wartości JSON pogrupowanych według liczby parametrów. Inne formaty nie są zgadywane.

Model otrzymuje jawną listę `exampleNovelty.forbiddenExampleArguments` i informację,
czy parser rozpoznał wejścia źródłowe. Zakaz powtarzania dotyczy przykładów w opisie;
testy mogą wykorzystywać źródłowe wejścia do sprawdzania wymaganych celów.
Recenzent otrzymuje wybrane przykłady i wszystkie testy. Surowa odpowiedź pozostaje
w audycie obok `exampleSelection`: liczby kandydatur i wybranych przykładów oraz
pominiętych indeksów (od zera) z powodami `SOURCE_INPUT` lub `DUPLICATE_GENERATED_INPUT`.
Polityka `novel-inputs-v1` uczestniczy w fingerprintach i jest zapisana w audycie.
Sam dobór nie dodaje wywołań modelu i nie oblicza oczekiwanych wyników.

Zakończone etapy zostają w `ai-attempts/<rewizja>/<UUID>.json`, a skrócony raport
w `rejected/<rewizja>.generation.json`. Powtórzenie próby zachowuje poprzednie audyty.
Wyjątkiem jest nagłe przerwanie procesu lub błąd zapisu; brak semantyki exactly-once.

Przyjęty wynik zapisuje też audyt w `ai-responses/<rewizja>.json`. Neutralny szkic
pozostaje w formacie 1.0, a payload CodeLobby ma dotychczasową strukturę.

## Znaczenie wyniku

Przyjęty szkic nadal ma `NEEDS_REVIEW`. Opinia recenzenta jest zapisana w audycie,
osobno od kontroli strukturalnej. `statementEquivalence`, `inputConstraints`,
`expectedResults` i `runnerExecution` w raporcie pozostają `NOT_RUN`, ponieważ
nie wykonaliśmy niezależnego dowodu ani uruchomienia. Dwa wywołania tego samego
modelu mogą popełnić ten sam błąd. Stare szkice nie uzyskują recenzji retroaktywnie.

Osobny proces zatwierdzenia publikacji i wykonanie w runnerze pozostają następnymi
etapami rozwoju. Ta zmiana odrzuca nowe propozycje, które nie przejdą kontroli;
nie blokuje wstecznie eksportu historycznych szkiców.

## Cache i ustawienia

Fingerprint uwzględnia kontrakt generatora: wersję, prompty etapów i schematy.
Stary cache pojedynczego wywołania nie zostanie uznany za wynik nowego przebiegu.
Ollama wysyła JSON Schema również w wiadomości oraz jawne parametry losowania.
Zmiana parametrów zmienia tożsamość backendu i cache. Seed nie zapewnia deterministyczności
między różnymi wersjami silnika i wag; tag modelu nie jest niezmiennym digestem.

Nie dodano generatora testów opartego na rozwiązaniu referencyjnym. Port
`TestDataProvider` pozostaje dostępny do przyszłych implementacji.

## Kontrakt quality-v2

W `quality-v1` model sam dobierał etykiety i mógł pominąć cel mimo zwrócenia
wymaganej liczby testów. W wersji v2 `testAssignments` wyznacza program.
Każdy cel otrzymuje dokładnie jedno obowiązkowe przypisanie. Dodatkowe testy mają
puste `coverageIds` i służą poszerzeniu zestawu o inne, unikalne dopuszczalne wejścia.
Polityka `mandatory-once-plus-extra-v1` zapobiega sprzecznym obowiązkom, np.
wielokrotnemu przypisaniu celu wymagającego dokładnie `n=1` przy zakazie duplikatów.
Suma przypisanych celów nadal musi pokrywać cały plan; pusty cel dodatkowego testu
nie pozwala pominąć żadnego obowiązkowego celu. Recenzent nadal ocenia rzeczywiste
pokrycie, a nie tylko obecność metadanych.
Odpowiedź Cases ma `tests` jako obiekt z obowiązkowymi kluczami `test001`, itd.
Wartości zawierają tylko `arguments`, `expected`, `comparison` i `purpose`.
Po kontroli kluczy aplikacja dołącza metadane. Publiczny format szkicu i CodeLobby
nadal zawiera dotychczasową listę testów. Zmiana kontraktu unieważnia stary cache.
Nie należy naprawiać odrzuconych v1 wyników przez dopisywanie etykiet do starych danych.

Schematy wartości integer/int i long zawierają granice typów Javy, również wewnątrz
tablic. Porównanie `UNORDERED_ARRAY` jest oferowane tylko dla wyniku tablicowego.
Walidator niezależnie kontroluje typy i zakresy. Kody `INVALID_VALUE_TYPE` oraz
`INVALID_COMPARISON` pozwalają wykorzystać istniejącą, ograniczoną korektę cases;
informacja zwrotna zawiera lokalizację błędu i wymagany typ/schemat. Nigdy nie ma
niejawnej konwersji, obcinania liczb ani zmiany znaczenia porównania.

`CaseDataLimits` udostępnia politykę `bounded-inline-v1`: do 128 elementów jednej
tablicy i 1024 punktów kodowych jednego napisu w jawnych argumentach i wynikach.
Limity są przekazywane również etapowi coverage. Maksymalny rozmiar kolekcji z
oryginału nie może stać się obowiązkowym celem, jeśli nie mieści się w tych limitach.
Program nie zmienia źródłowych constraints ani nie udaje testowania wydajności dla
dużych danych. Polityka uczestniczy w cache; odpowiedź przekraczająca limit może
wykorzystać istniejącą, pojedynczą korektę cases (`CASE_DATA_LIMIT`).

Adapter Ollamy zgłasza odebraną, ale odrzuconą odpowiedź przez `AiResponseException`.
Audyt zachowuje ją przed odrzuceniem, także dla `done_reason: length`, braku tekstu,
wywołań narzędzi i innych nieobsługiwanych kształtów. Komunikat CLI jest kontrolowany;
surowa odpowiedź jest wyłącznie dowodem w audycie, nigdy poprawnym szkicem.
Wyczerpanie wyjścia nie powoduje nieograniczonych ponowień. Jawny błąd usługi
powoduje wstrzymanie batcha, a odrzucona odpowiedź dotycząca pojedynczego zadania
pozostaje nieudaną próbą. Starszych niepełnych audytów nie można uzupełnić wstecz.
