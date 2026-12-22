# EBANX API (IPKISS)

API HTTP simples para gerenciamento de contas e movimentações (`deposit`, `withdraw`, `transfer`), desenvolvida em Java 25 com Spring Boot e armazenamento em memória.

## Requisitos

- JDK 25 (`JAVA_HOME` configurado para o JDK 25)
- O projeto inclui o Maven Wrapper (`mvnw` / `mvnw.cmd`), então não é necessário ter o Maven instalado.

## Como executar

Windows (PowerShell):

```powershell
.\mvnw.cmd spring-boot:run
```

Linux / macOS:

```bash
./mvnw spring-boot:run
```

Alternativa gerando e executando o JAR:

```bash
./mvnw package
java -jar target/ipkiss-1.0.0.jar
```

No Windows, substitua `./mvnw` por `.\mvnw.cmd`.

A aplicação sobe na porta `8080` por padrão. Para alterar, defina a variável de ambiente `PORT` ou passe `--server.port=<porta>`.

## Como rodar os testes

Windows (PowerShell):

```powershell
.\mvnw.cmd test
```

Linux / macOS:

```bash
./mvnw test
```

## Endpoints

| Método | Rota | Descrição | Respostas principais |
| --- | --- | --- | --- |
| `POST` | `/reset` | Limpa o estado em memória | `200 OK` (`OK`) |
| `GET` | `/balance?account_id={id}` | Consulta o saldo sem alterar estado | `200 OK` (`<saldo>`) ou `404 Not Found` (`0`) |
| `POST` | `/event` | Processa `deposit`, `withdraw` ou `transfer` | `201 Created` (JSON), `400 Bad Request`, `404 Not Found` (`0`) ou `422 Unprocessable Entity` |

### Exemplos

Depósito:

```json
POST /event
{"type": "deposit", "destination": "100", "amount": 10}
```

Resposta (`201 Created`):

```json
{"destination": {"id": "100", "balance": 10}}
```

Saque:

```json
POST /event
{"type": "withdraw", "origin": "100", "amount": 5}
```

Resposta (`201 Created`):

```json
{"origin": {"id": "100", "balance": 5}}
```

Transferência:

```json
POST /event
{"type": "transfer", "origin": "100", "amount": 5, "destination": "300"}
```

Resposta (`201 Created`):

```json
{"origin": {"id": "100", "balance": 0}, "destination": {"id": "300", "balance": 5}}
```

### Regras e tratamento de erros

- `deposit`: cria a conta se não existir ou soma ao saldo atual.
- `withdraw`: retorna `404` (`0`) se a conta de origem não existir; retorna `422` (`Insufficient balance`) se não houver saldo suficiente, mantendo o saldo inalterado.
- `transfer`: retorna `404` (`0`) se a origem não existir; retorna `422` (`Insufficient balance`) se não houver saldo suficiente, sem alterar origem nem criar/alterar destino. Transferências válidas atualizam origem e destino de forma atômica.
- Valores `<= 0`, campos obrigatórios ausentes/em branco, JSON inválido, números decimais (`accept-float-as-int=false`) ou overflow de `long` retornam `400 Bad Request`.
- Tipos de evento desconhecidos ou rotas inexistentes retornam `404 Not Found` (`0`).

## Principais decisões

- **Armazenamento em memória (`HashMap<String, Long>`)**: sem banco de dados, atendendo ao escopo do desafio e permitindo limpeza simples pelo `POST /reset`.
- **Separação simples de camadas**: `controller` cuida apenas de HTTP e tratamento de erros, `service` concentra as regras de negócio e o estado (agnóstico de HTTP), e `model` define os registros imutáveis de entrada/saída (`record` e `sealed interface`), sem abstrações desnecessárias.
- **Concorrência e consistência**: uso de `ReentrantReadWriteLock`, permitindo leituras simultâneas em `GET /balance` (sem efeitos colaterais) e garantindo atomicidade em depósitos, saques, transferências e reset.
- **Validações financeiras**: proteção contra overflow com `Math.addExact` antes de alterar qualquer saldo, rejeição de valores decimais na desserialização e rejeição explícita de saldo insuficiente com `422 Unprocessable Entity`.
- **Respostas de erro uniformes**: `ApiExceptionHandler` (`@RestControllerAdvice`) padroniza respostas de erro em `text/plain` sem expor stack traces (`server.error.whitelabel.enabled=false`).

## Expondo localmente com ngrok

Com a aplicação rodando na porta `8080`, execute em outro terminal:

```bash
ngrok http 8080
```
