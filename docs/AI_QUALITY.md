# Generowanie i kontrola propozycji AI

## Zakres

Nowy `generate` wykonuje do czterech żądań do jednego, jawnie wybranego backendu.
Nie przełącza modelu, nie ponawia wywołań i nie uruchamia wygenerowanego kodu.
Limit tokenów i timeout są stosowane oddzielnie do każdego etapu.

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
powtórzone wejścia zatrzymują generację. Powtórzenie przykładu źródłowego jest
sprawdzane deterministycznie, jeśli `exampleInputsRaw` da się odczytać jako sekwencję
wartości JSON pogrupowanych według liczby parametrów. Inne formaty nie są zgadywane.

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
Każdy cel otrzymuje test; dodatkowe testy są rozdzielane cyklicznie między cele.
Odpowiedź Cases ma `tests` jako obiekt z obowiązkowymi kluczami `test001`, itd.
Wartości zawierają tylko `arguments`, `expected`, `comparison` i `purpose`.
Po kontroli kluczy aplikacja dołącza metadane. Publiczny format szkicu i CodeLobby
nadal zawiera dotychczasową listę testów. Zmiana kontraktu unieważnia stary cache.
Nie należy naprawiać odrzuconych v1 wyników przez dopisywanie etykiet do starych danych.
