# Regras de negócio implementadas

Levantamento das regras de negócio "especiais" já implementadas no código — decisões de domínio
não-óbvias que vão além de validação genérica de campo (tamanho, formato, obrigatoriedade). Não inclui
regras de features ainda não construídas nem simples constraints de tamanho/formato de DTO.

## Importação de plataformas

- **Armazenamento privado e leitura limitada** (`PrivateImportFileStore`, `SafeImportReader`, `CsvRecordReader`): uploads recebem UUIDs internos, são gravados em arquivo temporário com limite/hash e publicados por rename atômico; falha remove apenas o temporário. ZIPs não são extraídos, seus paths são normalizados/validados antes de processar conteúdo, e bytes descomprimidos/CRC são verificados durante a leitura. CSV respeita RFC4180 e limita bytes por célula, por registro e colunas por registro.
- **Reserva idempotente por identidade de origem** (`ImportLedgerImpl.reserve`): a chave é dono + namespace + tipo de objeto + ID de origem. A reserva valida o dono do job mesmo quando já existe um vínculo, e usa `INSERT ... ON CONFLICT DO NOTHING` seguido de leitura na mesma transação; uma colisão concorrente não aborta a transação.
- **Transições do ledger** (`ImportLedgerImpl.updateState`, `isConsumed`, `markDeletedByTarget`): `IN_PROGRESS` não é consumido; `APPLIED`, `SKIPPED` e `TOMBSTONE` são. Só `IN_PROGRESS` pode ser finalizado; repetir a mesma transição terminal é idempotente, e estado/alvo/razão conflitante ou reserva ausente produz erro. Excluir o alvo marca o vínculo como tombstone durável.
- **Geração visual separada do lease** (`ImportJob`): `@Version` protege gravações concorrentes e `previewVersion` identifica mudanças no plano visível; checkpoint/lease não representam nova versão de seleção.
- **Progresso da aplicação é transacional e por geração** (`ImportWorker`, `ImportUnitTransaction`, `ImportApplyProgress`): o worker agrega o total uma vez ao iniciar APPLY e persiste `APPLIED`/`SKIPPED` junto ao checkpoint na transação da unidade. Escritores de listas, watchlist, templates e expansão de séries somam todas as mudanças da unidade, inclusive filhos. Itens `ABSORBED` e evidência auxiliar ficam fora do total. Alterar seleção/resolução invalida o resumo; retry, pausa, falha e cancelamento preservam os resultados já confirmados.
- **Importações novas do Trakt e do Letterboxd são publicadas juntas** (`ImportUnitTransaction.publish`, `ImportPublicationControl`): a aplicação de todas as unidades e a conclusão do job são confirmadas numa transação. As leituras continuam vendo os dados anteriores até a publicação. Durante a aplicação, as leituras que usam conclusões do Diário evitam recalculá-las sob o bloqueio de conteúdo do usuário. Cancelamento, falha e pausa para revisão revertem as alterações daquela tentativa. A instância que está publicando informa o progresso temporário em `stagedItems`, fora da contagem de itens aplicados. Outras instâncias retornam zero até que a transação confirme o resultado. Após o término da tentativa, esse contador volta a zero enquanto houver trabalho pendente. O worker mantém o bloqueio do job durante a publicação e confirma o sinal de cancelamento antes de concluir.
- **A publicação valida pendências antes de gravar** (`ImportPrePublicationValidator`,
  `ImportWorker.apply`): a pré-validação percorre lotes de até 200 itens. Conflitos de passada,
  divergências de contagem de listas e calendários ausentes ou vencidos entram juntos na fila de
  revisão antes de abrir a transação de publicação. A aplicação revalida o que pode mudar após a
  leitura. Expansões do Letterboxd preparam suas referências e seus calendários fora da transação,
  e referências verificadas são criadas com inserção idempotente na transação que as usa.
- **Cancelamento durante a publicação** (`ImportJobServiceImpl.cancel`, `ImportPublicationControl`): o endpoint retorna 200 para um job cancelado imediatamente e 202 com estado IMPORTING quando a publicação detém o bloqueio do job. O 202 confirma que o sinal de cancelamento foi registrado. Se a publicação chegou à decisão final sem um sinal registrado, o endpoint devolve 409. O worker verifica o sinal antes de confirmar as gravações. Uma tentativa encerrada como FAILED retorna 409 ao cancelar e remove o sinal antigo. A reativação também limpa o sinal na mesma transação e preserva o checkpoint confirmado.
- **Progresso de identificação é separado da validação** (`ImportWorker`, `ImportUnitTransaction`): uma agregação por geração fixa o total e limite ordinal inicial; só resultados de identificação dos itens desse prefixo atualizam `examinedItems`. Itens auxiliares inseridos depois da normalização ficam fora desse percentual. Validação, espera por serviço externo e espera por decisão têm fases próprias e não inventam porcentagens.
- **Fila de revisão é incremental, transacional e owner-scoped** (`ImportReviewQueue`, `ImportPreviewServiceImpl.reviewItems`): uma política única classifica pendências e ações permitidas; o job guarda contagem/revisão e cada item a última revisão visível mais um fingerprint do cartão. Mudanças são ordenadas por `(revision, itemId)` e lidas por cursor indexado sem contagem total; itens resolvidos emitem `REMOVE`, avisos informativos ficam fora da fila. A decisão pode enviar `expectedReviewRevisions` para validar o cartão sob lock do job; commit não prossegue enquanto restarem pendências.
- **Conflitos de grupo em listas importadas são revisados antes da aplicação** (`ImportListContentGroupReviewer`, `ImportReviewPolicy`): o destino existente define o grupo permitido; para uma lista nova, o primeiro membro resolvido estabelece o grupo. Membros de outro grupo entram na fila como `LIST_ITEM_CONTENT_GROUP_CONFLICT`, com opção de ignorar; o writer mantém a validação de grupo como última barreira. A revisão salva um marcador por lista para não reler seus membros após cada decisão de ignorar; resolver um alvo ou mudar o destino invalida esse marcador.
- **Jobs antigos mantêm a prévia paginada** (`resolution_progress_legacy`, `ImportJobDTO`): a migração marca gerações já em execução como legacy e a API informa `resolutionProgressAvailable=false`. O worker não publica um resumo/fila parcial para essa geração. Nova seleção desativa o marcador; uma pausa tardia cria somente o resumo necessário para expor sua pendência.
- **Aliases sem catálogo local** (`ExternalContentAlias`): a ponte conserva uma referência tipada a mídia/pessoa sem criar `Content`; `ck_external_content_aliases_typed_target` valida os IDs e `target_key` canônicos completos. Temporada zero é válida. A unicidade do candidato considera o escopo e trata ano nulo como igual.
- **Seed curada do Letterboxd** (`LetterboxdSeedLoader`): valida SHA-256 e cabeçalho do CSV embarcado antes da carga. O `ApplicationRunner` é habilitado por padrão e pode ser desligado por `app.import.letterboxd-seed.enabled=false`; a versão/checksum tornam a carga idempotente. A substituição remove somente aliases `CURATED_SEED` da proveniência do próprio arquivo, preservando aliases `BACKEND_VERIFIED` e `USER_CONFIRMED`; a carga não cria `Content` nem chama TMDB.
- **Datas e identidade dos CSVs Letterboxd** (`LetterboxdHistoryCsvParser`, `LetterboxdItemCsvParserImpl`): a coluna `Date` preserva a data de registro da origem em `sourceRecordedOn`; somente `Watched Date` pode preencher `watchedOn`. URI de diary/review identifica o evento; URI de watched/ratings/watchlist identifica o conteúdo. Notas de meia estrela são convertidas para escala inteira 1–10 sem arredondamento. O parser v7 da lista reconhece blocos de metadados/itens por registros CSV, não por linhas físicas.
- **Confiança e resolução de aliases** (`ExternalContentAliasServiceImpl`): aliases `USER_CONFIRMED` do próprio usuário prevalecem; na ausência deles, candidatos globais curados/verificados são avaliados por título normalizado, tipo e ano quando informado. Uma busca TMDB só grava `BACKEND_VERIFIED` global com um único resultado de título completo, tipo/ano compatíveis e página não truncada. Sem ano para conteúdo, com colisão ou cobertura incompleta, o resultado exige revisão; uma decisão do usuário fica restrita ao escopo dele. `UNAVAILABLE` não vira `NOT_FOUND`. Temporada/episódio sem alias requerem coordenadas da série e não usam busca plana. Lotes aceitam até 200 consultas distintas; um semáforo limita buscas simultâneas a quatro por processo.
- **Escolhas confirmadas substituem o alias anterior do usuário** (`ExternalContentAliasServiceImpl.remember`): ao confirmar outro alvo para a mesma consulta, o serviço serializa a substituição por chave de consulta e remove somente o alias `USER_CONFIRMED` daquele usuário; aliases globais e escolhas de outros usuários permanecem intactos.
- **Seleção e resolução versionadas** (`ImportPreviewServiceImpl.select`, `resolve`): mutações exigem propriedade do job e o `previewVersion` esperado, sob lock pessimista do job. Nova seleção incrementa geração e versão; resolução altera itens da geração atual e incrementa apenas a versão visível, sem copiar todos os itens. O digest usa job, versão e seleção serializada; alterações de lease/checkpoint não mudam a versão do plano.
- **Resoluções fechadas e limitadas** (`ImportResolutionOperation`, `ImportPreviewServiceImpl.resolve`): cada requisição aceita até 200 operações tipadas; todos os itens são validados contra job e geração antes da aplicação. O envelope de candidatos exige schema version 1, query tipada e IDs de candidato únicos; seleção manual sem query é rejeitada em vez de perder silenciosamente o alias. Lista de destino precisa pertencer ao usuário. Uma pessoa não pode ser alvo de watchlist, e uma categoria fixa não pode perder seu último indicado sem ser explicitamente aberta ou removida; o estado enviado no lote prevalece sobre o overlay anterior.
- **Registry vazio-safe de modos** (`ImportModeRegistry`): o contexto da aplicação pode iniciar sem handlers; quando disponível, um modo é despachado pela combinação exata de tipo de entrada e formato. A seleção encaminhada ao handler é tipada e não persiste dados de domínio por si só.
- **Identidade de listas avulsas separa origem forte de arquivo local** (`StandaloneListIdentityResolver.resolve`, `ImportWorker.resolveStandaloneListIdentities`): plataforma + conta externa estável + ID da lista reutilizam a identidade ZIP; sem essa tupla, a lista recebe namespace local do owner e fingerprint normalizado do conteúdo. Nome/filename não são identidade, e destinationListId sempre é validado contra o owner. A ausência de itens em `lists-lists.json` e de nome em uma lista avulsa permanece uma decisão explícita, nunca uma lista vazia fabricada.
- **Reimportação de lista avulsa preserva destino e edições** (`ImportSemanticFingerprint.ofList`, `StandaloneCollectionImportApplier.apply`, `ImportListWriterImpl.apply`): sem ID externo, plataforma+owner+fingerprint canônico de nome, descrição, itens ordenados e descrições é a identidade semântica; a leitura é paginada. Repetir o mesmo conteúdo reutiliza a lista sem substituir nome ou edições. Conta/ID externo reutiliza a identidade do ZIP e recebe alias semântico do owner, reservado antes da escrita. Alias tombstoned impede recriação por nova identidade externa; um destino estável já aplicado ou selecionado pelo owner continua sendo reutilizado.
- **ZIPs de plataforma respeitam seleção e ordem durável** (`TraktArchiveImportHandler`, `LetterboxdArchiveImportHandler`, `ImportWorker`): cada handler lê somente as categorias/listas selecionadas; evidência de assistido lida apenas para filtrar watchlist vira marcador auxiliar e não cria diário, assertion, nota ou review. O worker aplica eventos/expansões antes de resumos, opiniões, listas e watchlist; a sequência é ordenada por fase no banco e sobrevive a checkpoints/reinícios. Lista Trakt usa metadados separados dos itens e seu `item_count` declarado é validado antes da escrita.
- **O ZIP do Letterboxd distingue arquivos ativos e auxiliares pelo caminho** (`LetterboxdArchiveInspector.recordKind`, `LetterboxdArchiveImportHandler.normalize`): o Diário, reviews, notas, histórico assistido e watchlist vêm dos CSVs na raiz do export. Curtidas, registros excluídos e órfãos ficam fora da importação. Listas aceitam os CSVs nomeados diretamente em `lists/` e a forma anterior `list-v7.csv`.
- **Namespace de ZIP exige conta externa identificável** (`ImportPreviewServiceImpl.bindSourceAccount`): um arquivo sem `sourceAccountId` precisa receber `metadata.sourceAccount` na seleção antes da normalização. O namespace do ledger é baseado na plataforma + identificador estável escolhido pelo usuário; o backend não consulta conta remota nem usa o nome do arquivo como identidade.
- **Ambiguidade da nota mais recente tem código estável** (`HistoryNormalizationSupport.latestEvent`): se empate de datas ou eventos sem data impedirem identificar a visualização mais recente, o item `CURRENT_RATING` fica com `NORMALIZATION_ISSUE` e `issue` inicia por `LATEST_REVIEW_AMBIGUOUS`. A importação não anexa a nota a um evento arbitrário; o usuário corrige as datas conhecidas ou ignora a nota.
- **Evidência importada conservadora** (`ImportedWatchAssertion`): a cobertura permanece `UNKNOWN`; a afirmação não é uma linha de diário e não prova conclusão de temporada/série.
- **Marcadores assistidos sem evento viram placeholders** (`WatchedSummaryImportApplier.apply`, `WatchedSummaryReconciler`): com histórico selecionado, um `WATCHED_MARKER` sem DiaryEntry detalhada equivalente persiste como `ImportedWatchAssertion` de cobertura `UNKNOWN`; `Date` do Letterboxd não vira data assistida e contagem/data ausentes permanecem nulas. Se uma DiaryEntry correspondente já existe ou foi aplicada antes no mesmo job, o marcador é ignorado e ligado como `SKIPPED`. Evidência auxiliar de watchlist não é aplicada nem recebe vínculo de origem.
- **Resumos agregados Trakt não criam eventos de diário** (`HistoryNormalizationSupport.annotateTraktSummaryPreview`, `WatchedSummaryImportApplier`, `WatchedSummaryReconciler`): um resumo sem evento detalhado correspondente é sinalizado na prévia sem bloquear o commit. Se o banco não contém evento equivalente, a aplicação salva `ImportedWatchAssertion` com a data declarada e `plays`, cobertura `UNKNOWN`; não expande episódios nem cria `DiaryEntry`. Um evento detalhado da mesma mídia consome o resumo sem criar assertion. O vínculo usa alvo `IMPORTED_WATCH_ASSERTION`, compatível com a tombstone do wipe de série.
- **Marcadores assistidos sem diário não inventam eventos** (`WatchedSummaryImportApplier.apply`, `WatchedSummaryReconciler`): `WATCHED_MARKER` selecionado para histórico cria somente `ImportedWatchAssertion` de cobertura `UNKNOWN`, sem data ou `plays` inferidos e sem `DiaryEntry`; evento detalhado equivalente no diário atual ou anterior consome o marcador como `SKIPPED`. Marcador auxiliar usado apenas para watchlist não cria assertion nem vínculo de origem.
- **Opiniões importadas exigem passada completa comprovada** (`OpinionImportApplier.findCompletePass`): notas/reviews de SERIES/SEASON só são restauradas quando os eventos persistidos de uma mesma passada cobrem exatamente o escopo de episódios lançado pelo calendário atual. Sem evidência, o payload selecionado fica em `ImportDeferredRecord`, sem alterar nota/review. Rating isolado usa `ContentRatingService.restoreInitial` e preserva uma nota local existente; uma review nova mais recente pode atualizar a nota atual via `HistoricalOpinionRestoreService`, enquanto uma review antiga conserva somente sua nota de publicação.
- **Texto de review importado vira texto simples determinístico** (`ImportedReviewTextNormalizer`, `HistoryNormalizationSupport`, `ImportPreviewServiceImpl.previewReviewText`): entidades HTML são decodificadas, tags conhecidas de formatação são convertidas/removidas com quebras de parágrafo preservadas e tags desconhecidas continuam literais. Review acima de 20.000 caracteres mantém o item de origem pendente e editável; a prévia mostra texto limitado mais tamanho completo, e o payload original permanece no staging. Não truncar para persistir nem tratar como HTML executável. Se faltar evidência para publicar, preservar o payload em `ImportDeferredRecord`.
- **Outbox de bytes privados** (`ImportFileCleanupTask`): tarefas armazenam somente storage keys internas e não têm FK para conta/job, então a exclusão de dados de importação não perde a tarefa necessária para remover o arquivo.
- **Exclusão de conta durante upload** (`ImportUploadQuotaServiceImpl.prepareAccountDeletion`, `markStored`, `ImportJobServiceImpl.create`): a exclusão sincroniza com reserva/finalização pelo lock do owner, sem tomar o lock global de quota. A varredura usa keyset em lotes e agenda somente arquivos com digest confirmado; uma cópia ainda em andamento não recebe cleanup prematuro. Se a conta/job for removida antes de `markStored`, o upload finalizado repõe a tarefa de cleanup, evitando bytes órfãos.
- **Quota reservada antes da cópia durável e ao retomar** (`ImportUploadQuotaServiceImpl.reserve`, `reactivate`, `markStored`, `markFailed`): reserva, finalização, falha e retry usam os advisory locks na ordem global e depois owner; o limite de bytes soma todo job com `upload_size_bytes > 0`, inclusive `FAILED`. Exclusão de conta usa somente o lock do owner porque não altera a soma global. Criação e reativação conferem a quota sob lock antes da transição. A reserva e o job são confirmados numa transação curta antes de qualquer I/O do arquivo. A cópia compara o tamanho reservado e registra SHA-256; falha mantém bytes contabilizados até a remoção confirmada. Retry de falha de execução conserva a reserva existente sem somá-la de novo; retry sem fase executável não pode reabrir um arquivo destinado à limpeza. Retry rejeitado por quota retorna 429 e preserva o job falho.
- **Sessão verificada por operação** (`ImportArtifactReader`, `ReadableImportArtifact`, `ImportReadContext`): antes de inspecionar ou normalizar, o objeto é materializado em arquivo temporário privado e tamanho/digest são conferidos contra o job. Um handler pode abrir streams locais limitados na mesma sessão, sem novo GET; nenhum parser recebe conteúdo parcial ou não verificado.
- **Retry classifica storage e integridade separadamente** (`ImportWorker`, `ImportJobServiceImpl.retry`, `ImportUnitTransaction.failDeterministically`): outage de storage agenda retry não terminal preservando fase/checkpoint; objeto ausente ou divergente termina leitura como falha determinística. Retry manual revalida o objeto antes de reativar, retorna 503 sem mudar o job em outage e erro 500 genérico para fonte confirmada ausente/corrompida.
- **Colisão de chave nunca remove o objeto encontrado** (`ImportStorageKeyCollisionException`, `ImportJobServiceImpl.create`, `ImportUploadQuotaServiceImpl.markStorageCollision`): uma colisão confirmada encerra a reserva e libera seus bytes sem criar tarefa de cleanup; falhas incertas mantêm o caminho compensatório normal e podem enfileirar exclusão do objeto gravado pela própria operação.
- **Cleanup reconhece somente a claim atual** (`ImportCleanupJob.claimReadyTask`, `processTask`, `deferTask`): o `ready_at` retornado ao reivindicar a tarefa funciona como token de posse. Ack e defer condicionam ID, key e timestamp; quota só é liberada na mesma transação que remove a claim ainda vigente. DELETE do objeto continua fora da transação e é idempotente.
- **Staging multipart separado e concorrência limitada** (`ImportMultipartRequestGateFilter`, `ImportMultipartStagingDirectory`): o gate roda após autenticação/CSRF e autorização, antes do DispatcherServlet resolver o multipart; apenas `POST /imports` com `multipart/form-data` consome permit. O permit é liberado mesmo se o processamento falhar. O diretório temporário multipart é separado do storage durável e recebe permissões privadas quando suportadas.
- **Duração de filmes e episódios importados** (`ImportUnitTransaction.finishApplyChunk`, `ImportContentRuntimeWorker`): a conclusão da importação enfileira as durações ausentes de reproduções vinculadas ao histórico importado. A fila é compartilhada por filme ou temporada. O worker consulta o TMDB fora das transações de publicação e grava, em lote, apenas durações positivas do filme ou do episódio correspondente ainda sem valor local. Até quatro tarefas consultam o TMDB em paralelo. Filmes usam uma consulta de duração sem dados agregados e a resposta precisa ter o mesmo ID da tarefa. Indisponibilidade temporária usa espera exponencial entre tentativas, limitada a uma hora, com descarte após dez reservas expiradas ou malsucedidas. Se o executor já estiver encerrado ao receber a tarefa, sua reserva é liberada e a tentativa é devolvida à fila. Durações ausentes ou não positivas na resposta do TMDB continuam desconhecidas. O resumo do Diário soma os valores locais conforme forem preenchidos.
- **API de importação owner-scoped** (`ImportController`, `ImportJobServiceImpl`, `ImportPreviewServiceImpl.toPreviewItem`): o owner vem do principal UUID autenticado; consultas/mutações localizam job por `(jobId, ownerId)` e usam 404 indistinguível para ausência e job alheio. DTOs não serializam storageKey, payload bruto do parser, sourcePath ou recordLocator; a prévia retorna somente metadados permitidos e alvo/candidatos tipados. GET de estado/prévia/result não abre o arquivo de origem.
- **Upload depende de modo registrado** (`ImportJobServiceImpl.create`, `ImportModeRegistry.require`): combinações incompatíveis de inputKind/sourceFormat/platform ou sem handler são rejeitadas antes de reservar quota ou gravar bytes. O registry pode iniciar vazio; handlers sintéticos existem somente em teste.
- **Commit vinculado ao digest da prévia** (`ImportJobServiceImpl.commit`): `previewVersion` e SHA-256 atual precisam corresponder antes da transição `READY -> IMPORTING`; repetição da mesma confirmação enquanto importa ou após conclusão retorna o estado atual sem enfileirar outro commit. Estado, versão ou digest conflitante retorna 409.
- **Worker com lease e transação por unidade** (`ImportWorker`, `ImportUnitTransaction`): jobs executáveis são reivindicados com `SKIP LOCKED`; cada gravação valida dono ativo, token do lease, estado, versão da prévia e geração do plano sob lock do job. A unidade importada e a transição do ledger são confirmadas na mesma transação `REQUIRES_NEW`. Cancelamento/reclaim impede escritas por workers com token antigo; lotes mantêm checkpoint e podem ser retomados sem reaplicar unidades já confirmadas.
- **Resolução reaproveitável e limitada** (`PlatformContentResolver`, `ImportUnitTransaction`): lotes contêm até 200 itens e buscas deduplicam a consulta tipada por chave persistida em `normalized_content_key`. Respostas diretas, staged e remotas são gravadas em `ImportItem` por job/geração; `resolved_content_key` guarda a identidade canônica do alvo resolvido. A cache sobrevive a mudanças apenas de `previewVersion`, mas nunca atravessa jobs ou `planGeneration`. `MATCHED`, `AMBIGUOUS` e `NOT_FOUND` são reutilizáveis; `UNAVAILABLE` agenda retry com backoff e não é promovido a ausência terminal. O resolver valida owner, lease, versão e geração antes de buscar e antes de persistir.
- **Normalização de histórico sem gravação de fatos** (`LetterboxdHistoryNormalizer`, `TraktHistoryNormalizer`, `HistoryNormalizationSupport`): grupos são lidos por keyset em `ImportItem`, limitando memória a uma página de chaves e seus fragmentos; `source_event_key`, `resolved_content_key`, `parser_version` e `plan_generation` determinam união e isolamento. Diário e review do mesmo evento geram uma unidade; fragmento de review para um evento já consumido é absorvido sem enriquecer o evento. Marcadores sem diário continuam sem data. Rating atual de MOVIE/EPISODE só atualiza a visualização nova mais recente, nunca um evento já consumido; empate de data sem horário gera issue. Opiniões Letterboxd de SERIES são absorvidas pelo pai `SERIES_EXPANSION`, mantendo `reviewScoreAtPublication` separado de `currentRatingScore`; opiniões sem pai permanecem independentes. Conflitos de identidade/versão impedem a união.
- **Aplicação idempotente de eventos de diário e passadas** (`ImportEventDeduplicator`, `ImportPassPlanner`, `WatchEventImportApplier`, `ImportUnitTransaction`, `DiaryWatchCommandServiceImpl.recordPreparedImport`): a identidade canônica é dono + namespace + tipo de objeto + ID de origem. `APPLIED`, `SKIPPED` e `TOMBSTONE` ignoram o replay integralmente, mesmo se o payload mudou; só reserva nova ou `IN_PROGRESS` do próprio job pode avançar, enquanto reserva de outro job aguarda. A criação do `DiaryEntry` e o vínculo `APPLIED` são atômicos na unidade A7. Passadas existentes nunca são renumeradas; eventos distintos do mesmo namespace permanecem distintos mesmo na mesma data ou quando ambos não têm data. Coincidência de conteúdo/data com evento manual ou de outra plataforma exige vínculo a uma passada existente ou `SKIP_ITEM`; sem data, uma busca de candidatos por conteúdo, limitada a 200 eventos, aplica a mesma exigência. O overlay `linkExistingOnly` conserva a restrição durante a normalização da prévia e impede criar uma nova passada para copiar um provável duplicado. Se outra gravação ocupar a passada planejada, a unidade vira `PASS_ASSIGNMENT_CONFLICT` e não escolhe outro número silenciosamente. Preparação e resolução de conteúdo ocorrem antes de `UserContentMutationLock`, sem TMDB sob o lock. Exclusões de DiaryEntry mantêm o tombstone do ledger para impedir ressurreição por reimportação.
- **Handoff de conteúdo ainda não resolvido** (`NormalizedImportRecord`, `ImportUnitTransaction`, `ImportWorker.normalize`): `target` pode ser nulo somente quando o payload normalizado contém uma `AliasQuery` tipada válida. O staging persiste `resolved_target_json` como SQL `NULL` nesse caso; a fase RESOLVE executa a busca e não pode tratar JSON literal `null` como correspondência.
- **Limite total de registros por job** (`ImportWorker.normalize`, `ImportItemRepository.countByJobId`): `maxRecords` conta todos os `ImportItem` persistidos do job, inclusive gerações anteriores e registros de outros arquivos; a retomada soma os itens já salvos antes de aceitar novos. A tentativa de ultrapassar o teto encerra o job como `FAILED`, limpa a fase e não permite retry determinístico do mesmo plano.
- **Ordinal global para retomada entre arquivos** (ImportWorker.normalize): o worker atribui ordinais monotônicos à sequência normalizada completa antes de comparar o checkpoint. Reprocessar o ZIP desde o começo assim pula registros confirmados sem perder páginas posteriores cujos ordinais locais reiniciam; números de registro continuam no payload e rank de coleção permanece separado.
- **Limites de upload por modo** (`ImportLimits`, `ImportJobServiceImpl`, `ImportUploadQuotaServiceImpl`): o limite geral configurável se aplica a ZIP/lista/watchlist (50 MiB por padrão); `PICKS_TEMPLATE` usa o menor entre esse limite e `maxTemplateUploadBytes` (5 MiB por padrão), tanto antes da reserva quanto no storage durável/quota.
- **Substituição de plano invalida lease anterior** (`ImportPreviewServiceImpl.select`, `resolve`): ao avançar `previewVersion`/`planGeneration`, o job limpa `leaseToken`/`leaseUntil` e fica imediatamente elegível para a nova versão. Escritas do worker antigo continuam rejeitadas pela validação do token, versão e geração.
- **Compactação retomável de importação concluída** (`ImportUnitTransaction.finishApplyChunk`, `ImportItemRepository.compactAppliedPayloads`): payloads de itens `APPLIED`/`SKIPPED` são limpos em blocos de até 200 por transação. Se restarem payloads, o job volta à fila durável; `COMPLETED` só é gravado quando a verificação não encontra mais dados para compactar.
- **Cleanup não concorre com worker ativo** (`ImportCleanupJob`, `ImportUnitTransaction.lockRunnableJob`): `commit` rejeita `READY` após `expiresAt`; uma vez aceito, `IMPORTING` pode terminar mesmo depois do prazo original. Revalidação atrasada que devolve o root a `RESOLVING` cria uma versão nova e renova `expiresAt` por 24h. O cleanup UTC varre jobs/arquivos expirados a cada 15 minutos por padrão (`app.import.cleanup.cron` configurável); remoção acontece fora da transação e o tamanho reservado só é zerado depois de `delete` confirmado. No cleanup via outbox, o job associado precisa estar ausente ou irreversivelmente terminal antes de apagar o arquivo; estados ativos e falhas ainda retentáveis adiam a tarefa. Falha de remoção conserva os bytes e reprograma a tarefa. Um `FAILED` com fase executável continua retendo o arquivo para retry; uploads que falharam antes de obter fase não podem ser reativados.

## Opiniões de conteúdo (V80/V80_1/V98)

- **Repetição de criações com chave de idempotência** (`IdempotentPublication`, `UserActionExecutorImpl`) —
  Diário, Picks, itens de lista, denúncias e os alvos sociais do plano armazenam a resposta do primeiro
  pedido bem-sucedido sob usuário, operação e chave. A chave repetida com outro payload gera
  `409`. Nos alvos sujeitos a permissões, a repetição também verifica o acesso atual.

- **Ratings e reviews de longa duração ficam restritos a séries e temporadas** (`V80__create-content-opinions-and-diary-projections.sql`, `ContentReview.scoreAtPublication`): `content_ratings` aceita um rating por usuário/conteúdo, score inteiro de 1–10 e somente `SERIES`/`SEASON`. Toda `ContentReview` é `WRITTEN_REVIEW`, exige texto e `watch_number` positivo. Uma passada de `SEASON` aceita no máximo uma review escrita, enquanto `SERIES` pode ter várias. A nota `score_at_publication` não é incluída em updates JPA para preservar o snapshot quando o comentário é editado.
- **Ratings são guardados por passada completa e projetados para os leitores atuais** (`ContentRatingServiceImpl.set`, `writePassRating`, `remove`; `DiaryViewServiceImpl`): `ContentRatingPass` mantém uma nota por usuário/conteúdo/`watchNumber`; editar a mesma passada substitui sua nota e uma passada completa posterior cria outra linha. `ContentRating` continua como projeção única e versão global do usuário/conteúdo; somente ela entra nos agregados públicos, então rewatches não multiplicam votos. Se há uma passada incompleta posterior, a edição permitida continua ligada à passada atualmente avaliada. Excluir a nota atual remove só essa passada, revela a nota anterior mais recente ou apaga a projeção se não houver fallback. Ratings existentes antes da V98 são copiados como snapshots legados sem passada conhecida; se a evidência atual não identificar uma passada completa, uma edição permitida mantém essa identidade legada sem inventar um `watchNumber`.
- **O estado compacto da avaliação não monta a página do conteúdo** (`ContentRatingController.getCurrent`, `ContentRatingServiceImpl.getCurrent`): `GET /contents/{contentId}/my-rating` valida a referência local e lê apenas a nota atual e sua versão. Sem nota, ambos os campos retornam nulos; `MOVIE`/`EPISODE` e temporada 0 são rejeitados. O fluxo evita carregar `ContentPageDTO` ou consultar o TMDB apenas para obter `expectedVersion`.
- **Ratings e reviews separados preservam o diário legado de MOVIE/EPISODE** (`ContentRatingController`, `ContentReviewController`, `ContentRatingServiceImpl`): `/contents/{id}/my-rating` e a publicação em `/contents/{id}/reviews` aceitam somente SERIES/SEASON. MOVIE/EPISODE continuam usando `DiaryEntry.score` e `DiaryEntry.comment`; a escrita B4 não cria ratings globais para esses tipos.
- **Elegibilidade consulta calendário e histórico antes do lock e revalida sob `content-state`** (`OpinionEvidenceService.capture`/`revalidate`, `ContentRatingServiceImpl.set`, `ContentReviewServiceImpl.publish`): um rating novo ou review manual exige uma passada concluída atual, com todos os episódios regulares do escopo em um mesmo `watchNumber` e agenda completa. Um rating já elegível pode ser editado com episódios pendentes se ainda houver evidência assistida; sem qualquer evidência não é editável. O snapshot de revisão do histórico e a versão da agenda/projeção são comparados novamente dentro de `UserContentMutationLock`; nenhuma chamada remota ocorre enquanto esse lock está adquirido. O contexto público nunca vem do DTO.
- **Publicação manual é idempotente e atômica** (`ContentReviewServiceImpl.create`, `UserActionExecutorImpl`): `Idempotency-Key` é obrigatório e limitado a 128 caracteres. A review, eventual atualização do rating atual e recibo são confirmados na mesma transação. Repetir chave e payload retorna o mesmo recurso; reutilizar a chave com outro conteúdo, texto, nota ou versão retorna 409.
- **Nota publicada só altera o rating atual quando é comprovadamente a mais recente** (`ReviewPublicationOrder.compare`/`isNewLatest`, `ContentReviewServiceImpl.publish`, `HistoricalOpinionRestoreServiceImpl.restore`): comparação usa timestamp de origem quando disponível e data de origem na precisão de dia. Empate ou cruzamento inconclusivo entre dia e instante retorna `AMBIGUOUS` e não atualiza o rating; a decisão de conflito da importação fica na camada do job. `score_at_publication` permanece imutável ao editar o comentário.
- **Restauração histórica valida prova de domínio sem depender do importador** (`HistoricalViewingEvidenceVerifier.verify`/`revalidate`, `HistoricalOpinionRestoreServiceImpl.restore`, `ContentRatingServiceImpl.restoreInitial`): a evidência contém apenas a referência de mídia, passada, hash do escopo e IDs de eventos; o serviço confirma dono, conteúdo, passada, eventos persistidos e revisão/agenda antes de gravar. `validUntil` também limita a prova: escopo já expirado nunca satisfaz conclusão; para restauração de review, a prova incompleta mantém `UNKNOWN` sem reutilizar `contextJson` não comprovado. A revalidação final acontece sob lock depois da leitura da nota existente ou, para reviews, da unicidade da passada, fronteira de publicação e eventual rating atual; o verifier confere a expiração depois das próprias leituras de evidência, e a escrita ocorre sem outra consulta intermediária. Se uma prova antes completa expira durante essas leituras, a gravação falha com conflito para permitir nova verificação; rating inicial continua exigindo prova completa. Opinião sem texto não cria review nem ID fictício. As datas de origem preservam `Instant` ou `LocalDate` sem converter dia em meia-noite.
- **Review e rating têm ciclo de vida independente** (`ContentReviewServiceImpl.delete`, `ContentRatingServiceImpl.remove`): excluir uma review escrita não apaga nem recalcula `ContentRating`; somente `DELETE /contents/{id}/my-rating` remove a nota atual. Editar review altera apenas o texto e timestamp de edição, nunca contexto, passada, data de origem ou nota publicada.
- **A busca do review mais recente não carrega o histórico todo** (`ContentReviewRepository.findLatestScoredPublicationBoundary`, `V80_1__add-content-review-publication-order-index.sql`): a consulta lê apenas as fronteiras máximas com empates de timestamp/data e verifica separadamente linhas scored sem data; `idx_content_reviews_publication_order` cobre `(user_id,content_id,source_published_at,source_published_on,id)`.
- **Interações sociais pertencem à review escrita, não à conclusão calculada** (`ContentReviewSocialTargetReader`, `CommentServiceImpl.createCommentOnContentReview`, `LikeServiceImpl.likeContentReview`): reviews escritas aceitam curtidas e comentários; rating isolado e projeção de conclusão não são alvos sociais. A leitura valida visibilidade e bloqueio recíproco; a escrita também serializa a verificação de bloqueio. Comentários de autores bloqueados são filtrados antes da paginação.
- **Alvos de review preservam identidade e histórico** (`V81__add-content-review-social-targets.sql`, `NotificationTargetPreviewReader`, `ReportTargetResolverImpl`): `CONTENT_REVIEW` identifica reviews escritas em notificações e denúncias; `DIARY_ENTRY`/`REVIEW` continuam válidos para o diário de MOVIE/EPISODE. Não há mapa que redirecione IDs legados. Excluir uma review remove curtidas e comentários por FK em cascata, conserva snapshots de denúncias e não apaga nem recalcula a nota independente.
- **Leituras de opinião usam a fonte canônica por tipo** (`ContentViewerStateServiceImpl`, `ContentStatsServiceImpl`, `ContentPageStatsServiceImpl`): MOVIE/EPISODE continuam usando `DiaryEntry`; SERIES/SEASON usam um `ContentRating` atual por usuário, reviews textuais `ContentReview` e passadas `DiaryCompletionProjection`. A contagem e a distribuição públicas não multiplicam votos por número de reviews. Runtime e total de episódios continuam sendo derivados somente de eventos MOVIE/EPISODE.
- **Ratings atuais no All Time não são DiaryEntry nem reviews** (`CurrentRatingSummaryReader`, `AllTimeStatsReaderImpl`, `SummaryServiceImpl`): `currentSeriesAndSeasonTopRated` e `currentSeriesAndSeasonBottomRated` são listas tipadas de `ContentRatingSummaryDTO`; os campos antigos `topRated`/`bottomRated` continuam representando linhas históricas de diário. Não se fabricam UUIDs de `DiaryEntry` para ratings.
- **Agregados históricos usam eventos e projeções, sem marcadores legacy** (`DiaryEntryRepository`, `AllTimeStatsQueryRepository`): gêneros, década, país e séries distintas incluem séries encontradas em episódios ou projeções atuais; passadas são deduplicadas por série. As métricas de runtime e episódios continuam excluindo as projeções.

- **Elegibilidade de passadas SERIES/SEASON exige calendário comprovado** (`CalendarCompletionScopeLoader`, `CompletionCalculator`): cada passada deve conter todos os `EpisodeCoordinate`s reais do scope no mesmo `watchNumber`; temporada 0 e coordenadas não positivas não participam. SERIES valida cobertura global das temporadas regulares esperadas por `loadSeries`; SEASON usa apenas `loadSeason` e o `expectedEpisodeCount` da temporada alvo, sem depender de temporadas irmãs. Para SEASON, count positivo, tamanho exato da lista, coordenadas positivas únicas e datas conhecidas já lançadas são necessários; contagem ausente ou lista não confiável mantém a temporada inelegível. Uma passada de série exige ao menos um episódio lançado e fim conhecido de cada temporada iniciada; temporada futura com datas conhecidas e ainda não iniciada fica fora do scope. Datas ausentes, bônus que alterem a contagem, calendário incompleto ou `Unavailable` não produzem conclusão válida; `NotFound` continua distinto de indisponibilidade. `watchedAt` determina a data da conclusão quando presente, senão `watchedDate`; se o último evento necessário não tiver data assistida, `completedOn` fica nulo. `recordedAt`/ID só ordenam atividade e nunca inventam data assistida. `validUntil` usa a próxima estreia local e a cadência do calendário, com horizonte finito mesmo sem estreia anunciada.

## Search visual local

- **Contrato visual aditivo** (`SearchViewServiceImpl`): `GET /search/view` mantém os escopos externos
  existentes e também aceita `LIST`, `PICKS_TEMPLATE` e `USER`. O envelope sempre contém os cinco arrays
  tipados; somente o array do escopo solicitado é preenchido. A busca raw `GET /search` não muda.
- **Visibilidade de listas na busca** (`UserListViewRepositoryImpl`, modo `SEARCH`): o viewer enxerga
  suas próprias listas em qualquer visibilidade, listas `PUBLIC` e listas `FOLLOWERS` de donos que segue
  com relação `ACCEPTED`. A consulta aplica essa regra antes de paginar e contar; `PRIVATE` de outro usuário
  nunca entra no total.
- **Escopo visual de lista** (`UserListItemServiceImpl`): a agregação em lote mantém o `itemScope` coarse
  usado pelas regras de inserção e acrescenta `displayScope`, distinguindo `MOVIES`, `SERIES`,
  `MOVIES_AND_SERIES`, `SEASONS`, `EPISODES`, `MIXED`, `LISTS` e `EMPTY`. O card Search reaproveita a mesma
  agregação já usada pelo modelo visual de listas, sem consulta por card.
- **Busca de usuários** (`UserRepository.searchByNameOrUsernameForView`, `SearchUserViewReader`): nome e
  username usam correspondência parcial e ordem determinística de relevância. O card carrega relações e
  estatísticas em lote. `watchedCount` conta linhas de `DiaryEntry` com `ignore = false`, incluindo rewatches.
  Perfil privado expõe identidade e relação de follow, mas oculta descrição, watched, listas e seguidores,
  salvo para o dono ou para quem segue o perfil com `ACCEPTED`.
- **Bloqueios não são filtro universal de busca**: Search não oculta automaticamente perfis bloqueados nem
  expõe um campo de bloqueio. A tentativa de seguir continua protegida pelo `UserBlockAccessService` e usa
  o erro genérico de interação proibida.
- **Picks Templates na busca** (`PicksTemplateService.searchForView`): `origin` pode filtrar `OFFICIAL` ou
  `COMMUNITY`; a ordenação é exata, prefixo, contém, curtidas, criação e UUID. A montagem de capa, criador,
  categorias, contadores e estado `myPicksCount` continua centralizada no `PicksTemplatePreviewAssembler`.
- **Paginação e custo**: o limite visual é de 20 resultados. Previews de listas são limitados a cinco por
  lista e resolvidos em lote, com deduplicação de coordenadas. Não há N+1 de banco ou TMDB.

## UserBlock e efeitos sociais

- **Bloqueio é direcional e idempotente** (`UserBlockServiceImpl.block`/`unblock`): cada usuário
  administra apenas o par em que é `blocker`. Bloquear a si próprio retorna `400`; alvo inexistente
  retorna `404`. Repetir bloqueio ou desbloqueio retorna `204`; desbloquear um par ausente, inclusive
  um ID sem usuário, é no-op. Desbloquear não remove o bloqueio inverso.
- **Concorrência na criação, remoção e limpeza** (`UserBlockServiceImpl.block`/`unblock`): bloqueio,
  desbloqueio e follow usam o mesmo advisory lock PostgreSQL por par não ordenado de usuários. O insert
  ou delete do bloqueio e a remoção dos follows
  rodam na transação externa; uma falha na limpeza dá rollback em todas as alterações. O índice único e o
  CHECK de V72 protegem duplicatas e autobloqueio no banco.
- **Bloqueio desfaz follow nos dois sentidos** (`UserBlockServiceImpl.block`): remove relações
  `ACCEPTED` e `PENDING`, inclusive quando o bloqueio já existia. Desbloquear não restaura nenhuma.
  `UserBlockAccessServiceImpl.lockAndAssertInteractionAllowed` rejeita com `403` uma interação entre usuários
  bloqueados em qualquer sentido; `FollowerServiceImpl.followUser` e `acceptFollowRequest` o reutilizam
  (uma solicitação já removida pelo bloqueio retorna `404` antes da verificação de interação).
- **Perfil bloqueado expõe só identidade mínima** (`UserServiceImpl.getUserById`): a consulta de perfil
  mantém `id`, `username` e `name`, acrescenta `blockRelationship` (`NONE`, `BLOCKED_BY_ME`, `BLOCKED_ME`
  ou `MUTUAL`) e `isContentRestrictedByBlock`, e omite todos os outros campos. A resposta segura existe
  mesmo se o perfil for privado; a busca de usuários continua usando `UserPreviewDTO`.
- **Bloqueio é barreira recíproca para conteúdo pessoal** (`UserBlockAccessServiceImpl.assertContentVisible`):
  um par bloqueado recebe `404` ao consultar perfil detalhado, progresso, mapa de avaliações de episódios,
  diário/histórico/reviews, Top 5, watchlist, dropped, pessoas acompanhadas, listas de seguidores/seguindo,
  month/year in review, all-time stats, listas, Picks e templates. O guard roda antes de contagens, paginação
  ou enriquecimento TMDB. Terceiros continuam vendo conteúdo público; ao desbloquear, conteúdo volta a ficar
  disponível, mas follows e notificações removidos não são restaurados.
- **Previews de listas aninhadas também respeitam o bloqueio** (`UserListItemServiceImpl.getItemsWithState`,
  `UserListItemRepository.findVisibleChildListsByIdIn`): respostas raw e visuais omitem o preview da lista filha
  quando seu dono está bloqueado; a checagem dos filhos da lista é feita em lote antes de montar os itens.
- **Busca e descoberta excluem conteúdo do par antes da paginação** (`UserListViewRepositoryImpl`,
  `UserListRepository`, `PickRepository`, `PicksTemplateRepository`): listas, Picks e templates de autor
  bloqueado não aparecem nos resultados nem nas contagens de busca/descoberta. O preview do usuário continua
  pesquisável. Templates oficiais sem creator não são atribuídos a um usuário para fins de bloqueio.
- **Feed e notificações respeitam o bloqueio** (`FollowerRepository.findVisibleFollowedIdsByFollowerId`,
  `NotificationRepository`, migration V77): o feed parte somente de follows aceitos não bloqueados; agregados
  sociais registram todos os atores que contribuíram, e o bloqueio remove o agregado que inclui o outro usuário,
  mesmo quando o `latestActor` é uma terceira pessoa. Agregados legados com múltiplas interações e sem histórico
  de atores são removidos conservadoramente da caixa de entrada do par; os demais atores/recipients não são
  afetados. Notificações diretas do par também são removidas e novos eventos entre eles não são criados.
- **Interações concorrentes compartilham a trava por par** (`UserBlockAccessServiceImpl.lockAndAssertInteractionAllowed`,
  `CommentServiceImpl`, `LikeServiceImpl`, `FollowerServiceImpl.acceptAllPendingFollowRequestsFor`): a checagem
  acontece sob a mesma advisory lock do bloqueio e dentro da transação de escrita, impedindo follow, aceitação,
  resposta, comentário em alvo pessoal ou curtida após o bloqueio confirmar. Descurtir e remover follow continuam
  permitidos. Comentários raiz em Content global permanecem disponíveis; autores bloqueados são excluídos das
  páginas/contagens de comentários e das listas de reviews antes de ordenar e paginar.
- **Novos comentários e respostas** (`CommentServiceImpl.createCommentOnList`, `createCommentOnDiaryEntry`,
  `createCommentOnDroppedEntry`, `createCommentOnPick`, `createCommentOnPicksTemplate` e
  `assertInteractionsAllowed`): bloqueio nos dois sentidos impede comentar em recurso do outro usuário
  e responder a comentário dele, inclusive em Content global. Para Pick, tanto o dono do Pick quanto o creator
  do template são verificados e travados; comentários e curtidas em Pick seguem a mesma regra. Template sem
  creator não tem dono para verificar. Comentário raiz em Content não verifica dono, pois Content é compartilhado.
- **Edição de comentário** (`CommentServiceImpl.updateComment`): somente o autor pode alterar `text`
  (não vazio, até 280 caracteres) e, quando enviado, `containsSpoiler`. O alvo, autor, comentário-pai,
  curtidas e `createdAt` permanecem intactos; a edição atualiza `updatedAt`, não cria notificação e
  retorna o estado real de curtida do autor. Comentário inexistente ou de outro autor retorna `404`.
- **Filtrar antes de paginar e contar** (`CommentRepository.findVisibleBy*`, `countVisible*`,
  `findRecentVisible*` e `CommentPreviewAssembler`): autores bloqueados nos dois sentidos são excluídos
  na consulta SQL/JPQL, inclusive no COUNT, antes de LIMIT/OFFSET e antes do ranking das três prévias
  recentes. A ordenação da página continua `createdAt ASC, id ASC`; prévias usam os mais recentes.
  Isso cobre Content, listas, diário, dropped, Picks e templates. Contagens personalizadas de diário,
  dropped, listas (incluindo itens/progresso/detalhe), Picks e templates seguem o mesmo filtro.
  Agregados públicos de Content sem viewer permanecem globais. Comentários existentes não são apagados;
  ficam ocultos entre as duas contas enquanto o bloqueio existir.
- **Lista de bloqueados é privada** (`UserBlockServiceImpl.getBlockedUsers`): apenas bloqueios de saída,
  paginados por `PageRequestFactory`, ordenados por `createdAt DESC, id DESC`; cada item contém
  `user: PublicUserDTO` e `createdAt`, sem e-mail, credenciais ou dados de sessão do bloqueado.

## Settings e mídia de perfil

- **Leitura limitada e exclusiva do dono** (`SettingsViewServiceImpl.getSettings`): a identidade vem da
  sessão, o usuário é carregado uma vez, e ausência resulta em `404`. Perfil, privacidade, preferências
  e conta são mapeados explicitamente; somente `account.email` traz o e-mail do próprio dono.
  Senha/hash, `currentPassword`, role, tokens e dados de invalidação de sessão nunca são retornados.
  As prévias expõem apenas `id`, `username`, `name` e `profilePicture`.
- **Contagens completas com prévias de até dez** (`SettingsViewServiceImpl.getSettings`): seguidores e
  seguindo contam apenas `ACCEPTED`. Pendências e bloqueios de saída usam a primeira página de dez,
  por `createdAt DESC, id DESC`, com totais completos. Perfil público retorna zero pendências e array
  vazio sem executar a consulta de pendências. Não há leitura ilimitada truncada em memória, chamada
  TMDB ou cálculo de estatísticas de diário/gêneros; os usuários das prévias vêm nos fetch joins.
- **Foto e banner continuam sendo URLs** (`PatchUserDTO`/`UserServiceImpl.updateUser`):
  `PATCH /users/me` mantém `profilePicture` e `banner`, limitados a 2048 caracteres e validados como
  URL. Omitir/enviar null preserva o valor; null não remove banner. Não existe upload, multipart,
  armazenamento de arquivo ou endpoint dedicado para trocar/remover foto.
- **Edições simultâneas de perfil** (`UserServiceImpl.updateUser`): a checagem preliminar de credenciais
  devolve somente a indicação de mudança. O PATCH passa o ID do usuário para a transação de escrita,
  que carrega a linha sob bloqueio e reavalia as credenciais a partir do estado confirmado. Campos
  omitidos preservam os valores vigentes. A sessão JPA é limitada à transação em todos os perfis.
- **Remoção idempotente de banner** (`UserServiceImpl.removeBanner`): `DELETE /users/me/banner`
  responde `204`, limpa apenas `banner` e atualiza `updatedAt` quando havia banner. Se já era null,
  não salva nem altera timestamp. Ausência do dono retorna `404`. Exige autenticação e CSRF, sem senha
  atual, alteração da foto ou invalidação de sessões.

## Content

- **Cache HTTP privado nas leituras de catálogo** (`PrivateReadCacheAdvice`) — o backend calcula
  o ETag após a leitura autorizada e distingue sessões com `Vary: Cookie`. O estado do job de
  importação exige revalidação e usa um ETag calculado da versão, do estado e dos contadores.

- **Páginas por coordenadas TMDB consultam sem gravar** (`ContentPageServiceImpl.getPageByTmdb`) —
  usam a referência local quando existe e retornam dados TMDB com ID local nulo quando ela está
  ausente. A leitura não grava referência, metadados ou calendário. O progresso e a resenha escrita
  incluídos na página pertencem ao usuário autenticado.

- **Imagens servidas diretamente pelo TMDB retornam o `file_path` cru** (`TmdbImagePathBuilder`):
  poster, backdrop, profile, still e poster customizado usam paths como `/arquivo.jpg`, sem host ou tamanho. O
  cliente compõe a URL final. Grants de mídia dos Daily Games continuam sendo URLs assinadas pelo app.

- **Cards são projeções de leitura por coordenada, não referências novas** (`ContentCardAssembler`/
  `ContentCoordinate`): a montagem deduplica MOVIE/SERIES/SEASON/EPISODE por chave TMDB, consulta
  `ContentViewerStateService` somente quando uma faceta de viewer foi pedida e mantém `contentId` nulo
  quando a coordenada ainda não existe em `Content`. Nenhuma leitura de card chama
  `ContentService.getOrCreateReference` ou grava uma linha `Content`.
- **IDs locais de avaliação acompanham as respostas visuais existentes** (`TrendingServiceImpl`,
  `WatchlistEntryServiceImpl.getWatchlistView`, `UserListDetailViewServiceImpl`,
  `DiaryEntryServiceImpl.resolveBulkCompletionReferences`, `DiaryViewGroupingSql`): Trending propaga
  o `contentId` já resolvido pelo assembler; Watchlist e detalhe de lista usam o `Content.id` da relação
  persistida (o ID da linha Watchlist/UserListItem permanece outro campo). O bulk de diário inclui o ID
  que acabou de criar/reutilizar em cada `CompletionDescriptor`, evitando uma busca de referência depois
  do POST já existente; recibos anteriores à mudança recuperam IDs ausentes por uma consulta local em lote.
  Diário agrupado mantém `content` como card visual de série e expõe
  `ratingContentId` separado: SERIES aponta à série, SEASON só recebe alvo quando uma única temporada
  está representada; grupos multi-temporada ou EPISODE não oferecem rating. GETs não criam referências.
- **Facetas são seletivas** (`ContentCardFieldSet`/`ContentCardAssembler`): `BASIC_METADATA` usa o
  metadata canônico leve; `TMDB_VOTE_AVERAGE` reutiliza essa mesma consulta TMDB. `STATS`,
  `VIEWER_STATE`, `WATCHLIST_MEMBERSHIP`, `WATCHLIST_PROGRESS` e `SOCIAL_METADATA` só são carregados
  por consumidores que os pedem; pedir `STATS` também inclui `TMDB_VOTE_AVERAGE`. `WATCHLIST_MEMBERSHIP`
  expõe apenas `inWatchlist`; `WATCHLIST_PROGRESS`
  inclui também `dropped` e contagens de episódios. `VIEWER_STATE` também expõe `myReview`, usando a
  fonte do tipo (`DiaryEntry` para MOVIE/EPISODE e `ContentReview` para SERIES/SEASON). Stats continuam
  agregados com a política pública; estado pessoal e poster customizado são resolvidos fora do cache
  TMDB e no contexto correto de viewer/dono.
- **Médias comunitárias acompanham a nota TMDB da mesma mídia** (`ContentStatsServiceImpl`,
  `ContentPageStatsServiceImpl`, `ContentCardAssembler`, `PersonCreditViewAssembler`,
  `UserListItemPageReaderImpl` e `SummaryServiceImpl.getEpisodeRatingsGrid`): as respostas que expõem
  uma média pública também incluem `tmdbVoteAverage`. Cards e créditos de pessoa resolvem o valor
  apenas para os itens retornados; a grade por episódio e os cards filhos da página reutilizam as
  médias das respostas de temporada/episódio já buscadas. Um `tmdbVoteAverage` conhecido como null
  também conta como resolvido e não dispara outra busca por episódio. Falha opcional ou ausência no
  TMDB retorna null sem apagar nem falhar a média comunitária.
  `ContentDetailsServiceImpl` reaproveita o `vote_average` do detalhe já carregado. Os valores TMDB
  nunca são persistidos em `Content`; médias pessoais e `episodeAverageRating` do dono da lista não
  mudam de semântica.
- **Falha de metadata não remove a linha** (`ContentPreviewStatus`): `AVAILABLE`, `PARTIAL` e
  `UNAVAILABLE` distinguem completude sem fabricar título, poster, data ou runtime. Os modelos de tela
  preservam referências, texto, contadores e paginação mesmo quando o card não pode ser completado.
- **Metadata básica pré-preenchida ainda recebe gêneros canônicos quando a tela os promete**
  (`ContentCardSpec`/`ContentCardAssembler`): título, poster, data e runtime conhecidos não pulam a
  consulta leve se gêneros ainda não foram fornecidos; o resolver continua sendo uma leitura cacheada,
  sem criar `Content`.
- **Cards de EPISODE usam o backdrop da série-pai** (`ContentCardAssembler`): título, poster, data e
  runtime continuam vindo dos metadados do episódio, mas `backdropPath` é enriquecido pela consulta
  cacheada da série. Sem ID ou backdrop da série, o campo fica nulo; o still do episódio não é fallback.
- **Cache compartilhado nunca contém estado sensível do viewer** (`TmdbClient.getCardMetadata` e
  `ContentCardAssembler`): o cache canônico é chaveado pela coordenada e idioma e pode ser reutilizado
  entre usuários; viewerState e customPosterUrl são obtidos fora dele. O cache de Trending segue a
  mesma separação.

- **A composição da página não cria referências `Content` para pais ou filhos ausentes**
  (`ContentPageServiceImpl`, `ContentDetailsServiceImpl` e `ContentChildCardAssembler`): `GET /contents/{contentId}/page`
  monta os cards por coordenada TMDB. Uma coordenada ainda não referenciada localmente mantém
  `contentId` nulo, mas conserva type, IDs TMDB, título, poster, data e runtime resolvidos; suas
  estatísticas ficam zeradas. MOVIE não tem seções; SERIES tem temporadas e até quatro episódios
  recentes; SEASON tem episódios e as temporadas regulares da série, mesmo sem referência local da
  série pai; EPISODE não tem seções e resolve a navegação pelas coordenadas compostas do próprio
  episódio, sem exigir uma linha `Content` para a temporada pai. Os vizinhos usam a ordem dos
  episódios do TMDB; nas bordas, a resolução usa a temporada regular anterior/seguinte mais próxima,
  ignora a temporada 0 e escolhe o último/primeiro episódio listado. Uma leitura opcional de temporada
  vizinha indisponível deixa somente aquela direção vazia; a leitura não cria linhas `Content`.
- **Cards de temporada retornam a contagem de episódios lançados** (`ContentChildCardAssembler`):
  `sections.seasons[].airedEpisodeCount` usa `SeasonSummaryDTO.airedEpisodeCount` quando disponível.
  Na página SEASON, o resumo TMDB da série não traz essa contagem para as temporadas vizinhas; uma
  leitura em lote de snapshots só preenche o campo quando o calendário está completo e atual,
  validado contra `SeasonSummaryDTO.episodeCount`. Conta episódios distintos com data de lançamento
  conhecida até hoje. Não dispara busca TMDB adicional apenas para calcular a contagem; sem fonte
  confiável retorna null.
- **Estado de temporadas nos cards de página usa o histórico de episódios do viewer**
  (`ContentPageSeasonStateService`): em `sections.seasons` de páginas SERIES e SEASON, a assistência
  e a última visualização são derivadas em lote de `DiaryEntry` de episódios do viewer autenticado.
  Um calendário completo e vigente fornece o denominador mesmo sem eventos: cobertura vazia/parcial/
  integral entre episódios regulares lançados resulta em `UNWATCHED`/`PARTIALLY_WATCHED`/`WATCHED`,
  com `watchedEpisodeCount` e `releasedEpisodeCount` coerentes; episódios futuros não entram.
  Replays do mesmo episódio contam uma vez, mas a data é o maior `watchedDate`, recorrendo à data de
  criação. Uma projeção de conclusão só mantém `WATCHED` quando a agenda não dá contagens confiáveis;
  agenda confiável mais recente decide o estado mesmo quando contradiz a projeção. Séries agregam
  somente pares de contagens confiáveis das temporadas, sem usar `airedEpisodeCount` de catálogo como
  total substituto. Calendário ausente, vencido ou incompleto não inventa o denominador; eventos sem
  calendário confiável podem disparar refresh assíncrono. Tentativas sem resultado remoto recebem
  cooldown curto e limitado em memória; elas não marcam o calendário como completo nem apagam
  snapshots. A consulta por coordenada também resolve cards sem referência `Content`. O rating vem da
  referência `Content` local via resolução de viewer em lote; sem essa referência `myRating=null`.
- **Imagens da página usam a hierarquia de mídia** (`ContentDetailsServiceImpl` e `ContentPageServiceImpl`): `EPISODE.posterPath`
  usa o poster da temporada e `EPISODE.backdropPath` usa o still do próprio episódio; `SEASON.posterPath`
  usa o poster da temporada e `SEASON.backdropPath` herda o backdrop da série. Se o TMDB não fornecer
  uma dessas imagens, o campo fica nulo. `metadata.presentationPosterPath` usa `details.posterPath` e
  cai para o still em `details.backdropPath` quando o poster da temporada não está disponível.
  `metadata.presentationCrew` expõe a equipe herdada da série com
  `crewInherited=true`; créditos da série não são apresentados como créditos próprios do episódio.
- **O estado do viewer separa eventos de opinião e conclusão calculada** (`ContentViewerStateServiceImpl`):
  MOVIE/EPISODE usam `DiaryEntry` para nota, review, data, passada e `latestDiaryEntryId`; SERIES/SEASON
  usam o rating atual em `ContentRating`, reviews textuais em `ContentReview` e passadas atuais em
  `DiaryCompletionProjection`. Para opinião, `currentRatingVersion` é a versão do rating e
  `reviewsCount`/`reviewIds` incluem todas as reviews com texto, sem limitar a prévia `myReview`.
  Uma projeção atual pode confirmar `WATCHED` sem fabricar contagens de episódios. A consulta de
  `DiaryEntry` para o estado direto só inclui MOVIE/EPISODE. `inWatchlist`/`dropped` só consultam
  referências MOVIE/SERIES; `lists` continuam sendo resolvidos por conteúdo direto.
- **O progresso agregado de SERIES e SEASON vem de episódios, com projeção atual como prova de conclusão**
  (`ContentStateResolver`/`ContentViewerStateServiceImpl`): sem uma projeção atual, `watchedEpisodeCount`
  conta coordenadas distintas `(seasonNumber, episodeNumber)` realmente assistidas, ignorando rewatches e
  Specials da temporada 0; `releasedEpisodeCount` conta somente episódios regulares já lançados. Uma
  `DiaryCompletionProjection` atual pode confirmar `WATCHED` sem criar eventos nem preencher contagens
  que não estejam comprovadas. MOVIE e EPISODE usam somente eventos diretos.
- **Progresso de temporadas e séries usa calendários confiáveis em lote**
  (`ContentWatchProgressRepository`, `ContentViewerStateServiceImpl`, `ContentPageSeasonStateService`): cards
  e páginas contam coordenadas distintas de episódios regulares com `releaseDate <= hoje`, cruzadas com os
  eventos do viewer autenticado. Reprises e temporada 0 não aumentam os contadores; episódios futuros ficam
  fora do denominador e, quando lançados, podem mudar `WATCHED` para `PARTIALLY_WATCHED` sem nova escrita no
  diário. O calendário precisa ter marcador completo, coordenadas e datas consistentes, `nextCheckAt` vigente,
  além de corresponder à região/idioma do viewer. A série só agrega temporadas com marcadores completos cujo
  total esperado corresponde ao marcador SERIES. Calendário confiável sem lançamentos resulta em `UNWATCHED`
  com `0/0`; ausência de evidência confiável preserva `UNKNOWN`, salvo uma projeção atual de conclusão, que
  confirma `WATCHED` sem inventar contagens. As consultas são feitas uma vez por lote de coordenadas e a
  projeção de passada deixa de sobrepor contagens atuais comprovadas. `ContentDetailsServiceImpl` só publica
  um marcador SERIES completo quando o resumo atual contém todas as temporadas regulares e cada agenda
  correspondente foi recebida remotamente e representada integralmente; leituras parciais preservam a
  validade anterior do calendário em vez de rebaixá-la.
- **As estatísticas da página respeitam privacidade e tipo de opinião** (`ContentStatsServiceImpl`,
  `ContentPageStatsServiceImpl`, `ContentRatingRepository`): MOVIE/EPISODE continuam agregando eventos
  `DiaryEntry`; SERIES/SEASON usam um `ContentRating` atual por perfil público, reviews com texto e
  projeções de conclusão atuais. `ratingsCount` e os buckets de `ratingsDistribution` também usam
  ratings atuais deduplicados por usuário para SERIES/SEASON. Passadas de conclusão não entram em
  contagem de episódios nem runtime.
  `ContentStats` mantém o mesmo shape de resposta. `visibleReviewsCount` usa a mesma visibilidade
  linha a linha do endpoint de reviews e inclui DIARY, DROPPED e CONTENT_REVIEW.
- **Reviews de conteúdo usam visibilidade por autor e ordenação no banco** (`DiaryEntryRepository`/
  `DiaryEntryServiceImpl`): um item é visível quando o autor é público, é o próprio viewer ou é seguido
  pelo viewer com `FollowStatus.ACCEPTED`; `PENDING` nunca concede acesso. O resultado pode misturar
  `DiaryEntry` e `DroppedEntry`, identifica a origem em `source`, inclui `reviewer` como `UserPreviewDTO`
  e resolve o pôster customizado pelo par autor/conteúdo. `RECENT` é o padrão e ordena por criação/id
  decrescentes; `POPULAR` usa likes e depois criação/id; `FOLLOWING` restringe aos autores seguidos com
  status `ACCEPTED`.

- **Campos obrigatórios dependem do `type`** (`ContentServiceImpl.validate`):
  - `MOVIE`/`SERIES`: exigem `tmdbId`; `seriesTmdbId`, `seasonNumber` e `episodeNumber` devem vir nulos.
  - `SEASON`: exige `seriesTmdbId` + `seasonNumber`; `tmdbId` e `episodeNumber` devem vir nulos.
  - `EPISODE`: exige `seriesTmdbId` + `seasonNumber` + `episodeNumber`; `tmdbId` deve vir nulo.
  - Motivo: TMDB não tem lookup direto por id para season/episode (só a rota composta
    `/tv/{seriesId}/season/{n}`), então o `id` próprio deles não serve como referência isolada.
- **Get-or-create idempotente e resistente a corrida** (`ContentServiceImpl.getOrCreateReference`/
  `resolveConcurrentCreation`): busca por `tmdbId`+`type` (ou `seriesTmdbId`+`seasonNumber`+`episodeNumber`+`type`);
  se dois requests concorrentes tentam criar a mesma referência inexistente, o `insert` que perder a
  corrida da `DataIntegrityViolationException` sempre busca de novo **primeiro** — só depois de a
  busca não achar nada é que o nome da constraint violada é mapeado para um `409` específico
  (`uq_contents_season_finale`/`uq_contents_series_finale`). Essa ordem importa: quando duas
  requisições concorrentes criam o mesmo episódio/temporada já marcado como finale, o Postgres pode
  reportar a constraint de unicidade de finale em vez da de chave natural (ordem de checagem não é
  garantida quando o mesmo `insert` viola as duas); mapear o nome antes de buscar de novo rejeitaria
  como `409` uma criação concorrente legítima e idêntica à que já existe, em vez de devolvê-la.
- **Registrar uma temporada ou episódio também garante a referência global da série**
  (`ContentServiceImpl.ensureSeriesReference`): ao criar um novo `SEASON`/`EPISODE`, os metadados
  da resposta TMDB que já confirmou a série são usados para criar ou completar `Content(type=SERIES,
  tmdbId=seriesTmdbId)`. Isso permite que filtros de gênero herdados consultem a série persistida,
  sem armazenar gêneros na temporada/episódio, fazer outra chamada TMDB ou inserir a série como item
  da lista. A criação da referência pai usa transação física própria; numa colisão concorrente, o
  serviço relê a série vencedora e reconcilia metadados ausentes antes de criar o filho.
- **No máximo um `Content` pode reivindicar cada flag de finale** — `uq_contents_season_finale` (um `EPISODE` por temporada com `is_season_finale = true`) e `uq_contents_series_finale` (uma `SEASON` por série com `is_series_finale = true`), ambos índices únicos parciais adicionados em `V11__add-finale-flag-uniqueness-constraints.sql`. Violação vira `409` (`ContentServiceImpl.resolveConcurrentCreation`/`extractConstraintName`). Exceção: `isSeriesFinale` numa `SEASON` e `isSeasonFinale` num `EPISODE` têm cada um uma única via de mutação, espelhadas uma na outra — `ContentServiceImpl.clearPreviousSeriesFinale` transfere `isSeriesFinale` da temporada-finale antiga para a nova apenas quando a temporada nova tem número maior que o da finale já registrada (cenário de série revivida com uma temporada posterior), e `ContentServiceImpl.clearPreviousSeasonFinale` faz o mesmo pra `isSeasonFinale` entre episódios da mesma temporada (cenário de temporada que ganha um episódio extra/atrasado depois do finale antigo já ter sido logado). Em ambos os casos, se o novo número for igual ou anterior ao da finale já registrada, a criação é rejeitada com `409` em vez de transferir. Junto do backfill de `ContentServiceImpl.reconcileExisting` (ver abaixo), são os três únicos lugares em todo o código onde uma linha de `Content` já existente é alterada.
- **`clearPreviousSeasonFinale` também limpa `isSeriesFinale` do episódio demovido, não só `isSeasonFinale`**
  (`ContentServiceImpl.clearPreviousSeasonFinale`) — um `EPISODE` pode acumular as duas flags juntas
  (ele é o finale da temporada **e** o hint de que essa temporada é o finale da série). Quando um
  episódio posterior assume `isSeasonFinale`, o antigo perde as duas, não só `isSeasonFinale`: como
  `isSeriesFinale` num `EPISODE` é um hint condicionado a ele ser o finale da temporada (ver
  `CLAUDE.md` § Avoid), um episódio que deixou de ser finale de temporada não tem mais legitimidade pra
  também reivindicar finale de série — deixar a flag antiga presa nele seria dado órfão, inconsistente
  (`isSeasonFinale=false` com `isSeriesFinale=true` no mesmo episódio). Só limpa se de fato estava
  `true` (não sobrescreve um `null` já ausente). Diferente de `clearPreviousSeriesFinale`, isso não
  transfere `isSeriesFinale` pro episódio novo — o cliente precisa reenviar o hint explicitamente ali se
  quiser que ele também carregue esse status.
- **`validate()` rejeita `isSeriesFinale=true` num `EPISODE` sem `isSeasonFinale=true` no mesmo request**
  (`ContentServiceImpl.validate`, bloco `case EPISODE`, adicionado 2026-09-06 — item 2 de
  `docs/pending/erros-silenciosos-sem-400-2026-09-04.md`) — como `isSeriesFinale` num `EPISODE` só faz
  sentido como hint condicionado a ele também ser o finale da temporada (ver bullet acima), um
  `EPISODE` com `isSeriesFinale=true` e `isSeasonFinale` ausente ou `false` é um estado logicamente
  contraditório. Antes disso, `POST /contents/reference` aceitava essa combinação com `200`,
  persistindo uma linha `Content` com metadados de finale contraditórios; esses hints são usados pelo
  bulk e pela reconciliação de `Content`, não para criar DiaryEntry de conclusão. Checagem em
  `Boolean.TRUE.equals(...)`, então `isSeasonFinale=null` (o default) também
  é rejeitado junto com `isSeasonFinale=false` explícito.
- **Limpar a finale antiga e criar o novo `Content` commitam atomicamente** (`ContentServiceImpl.getOrCreateReference`):
  `clearPreviousSeriesFinale`/`clearPreviousSeasonFinale` rodam dentro da mesma lambda `REQUIRES_NEW`
  (`NewTransactionExecutor`) que cria e salva o novo `Content`, não numa transação separada anterior.
  Isso evita que uma falha entre as duas escritas deixe a metadata de finale parcialmente atualizada;
  projeções de completude são calculadas a partir dos eventos e do calendário, independentemente dessas
  duas escritas — ambas commitam ou dão rollback juntas,
  independentemente de `getOrCreateReference` ter sido chamado com ou sem transação ambiente
  (`POST /contents/reference` direto, ou de dentro de `POST /diary`).
- **Reenviar um `Content` já existente com um valor diferente do já salvo é rejeitado, não ignorado
  silenciosamente** (`ContentServiceImpl.assertNoMetadataMismatch`, executado sobre a linha relida com
  `findByIdForUpdate` dentro da transação isolada de `reconcileExisting`) — se o request novo manda um valor
  não-nulo de `isSeasonFinale`/`isSeriesFinale` (os únicos dois campos ainda client-supplied — ver
  abaixo) que diverge de um valor **também não-nulo** já persistido pra aquela mesma chave natural,
  `409` em vez de devolver silenciosamente a referência antiga sem aplicar a correção. Um request que
  omite o campo (`null`) nunca conflita — só valores explicitamente diferentes. A mesma checagem ainda
  existe pra `runtimeMinutes`/`genres`/`releaseYear`/`countries`, mas como nenhum deles é mais
  client-supplied (ver regra abaixo), só dispara na prática se duas derivações do TMDB pra mesma chave
  natural discordarem entre si (o dado mudou no próprio TMDB entre duas chamadas) — um cenário raro,
  não um vetor de ataque de cliente.
- **Quando o valor já persistido é `null` (nunca foi setado), um valor novo não-nulo é gravado na
  `Content` existente em vez de gerar conflito ou ser descartado** (`ContentServiceImpl.reconcileExisting`) —
  a decisão de preencher cada campo usa a linha relida com bloqueio dentro da transação isolada, preservando
  dados preenchidos por uma chamada concorrente. Vale pros seis campos
  (`isSeasonFinale`, `isSeriesFinale`, `runtimeMinutes`, `genres`, `releaseYear`, `countries`), cada um
  checado e preenchido independentemente dos outros na mesma chamada. Bug corrigido em 2026-08-31 pras
  duas flags de finale (sem isso, o fallback do bulk e a metadata de `Content` poderiam não identificar
  a temporada/episódio finale já existente).
  `isSeasonFinale`/`isSeriesFinale` reaproveitam a lógica de transferência-pra-frente
  (`clearPreviousSeasonFinale`/`clearPreviousSeriesFinale`) dentro da mesma transação `REQUIRES_NEW`, pra
  não deixar duas linhas reivindicando a mesma flag ao mesmo tempo; se a gravação perder uma corrida
  concorrente (`DataIntegrityViolationException` na constraint de unicidade de finale), devolve a
  referência existente sem aplicar o backfill em vez de propagar erro — mesmo padrão de fallback
  idempotente usado em `resolveConcurrentCreation`. Os outros quatro campos não têm constraint de
  unicidade própria, então o `catch` ali é só defensivo.
- **`runtimeMinutes`, `genres`, `releaseYear` e `countries` deixaram de ser client-supplied em
  2026-09-03 — o backend sempre os deriva do TMDB sozinho, e um cliente que os enviar recebe `400`**
  (`ContentServiceImpl.validate`, `resolveNewContentMetadata`, `backfillMissingTmdbMetadata`). Ainda
  são a 3ª, 4ª, 5ª e 6ª exceções à imutabilidade de `Content` (ver `CLAUDE.md` § Avoid), só que agora
  nenhum dos quatro chega por input de cliente — fecha um gap onde qualquer usuário autenticado podia
  gravar um valor incorreto (inflando `totalMinutesWatched`/`genreCounts` pra sempre, já que `Content`
  é compartilhado entre todos que referenciam o mesmo `tmdbId`).
  - **`MOVIE`/`SERIES`**: `genres`, `releaseYear`, `countries` (e `runtimeMinutes`, só pra `MOVIE` —
    `SEASON`/`SERIES` não têm uma duração própria única) são extraídos da mesma resposta
    `getMovieFullDetails`/`getTvFullDetails` que já é chamada pra verificar a existência do `tmdbId` no
    TMDB (`resolveNewContentMetadata`) — nenhuma chamada TMDB extra em relação ao que já existia antes
    dessa mudança. `genres` alimenta `genreCounts` (contagem de títulos, não soma de minutos);
    `releaseYear`/`countries` alimentam as agregações por década/país de Month/Year in Review e All
    Time Stats (adicionados em 2026-08-28, ver `docs/context/telas.md`); `runtimeMinutes` (`MOVIE`)
    alimenta `totalMinutesWatched`/`minutesWatchedLast30Days` (ver § User / Auth).
  - **`EPISODE`**: `runtimeMinutes` é derivado de duas formas, dependendo de quem chama
    `ContentService.getOrCreateReference(dto, trustedRuntimeMinutes)`. Chamadores internos que já
    buscaram os dados da temporada no TMDB por outro motivo (`DiaryEntryServiceImpl.bulkLogSeason`/
    `bulkLogSeries`, via `POST /diary/bulk`; e, desde 2026-09-04,
    `withDerivedEpisodeFinaleFlags`/`resolveContentRefForCreation` em `POST /diary` de uma entrada
    individual, que já busca a temporada pra derivar `isSeasonFinale`/`isSeriesFinale`) passam
    `trustedRuntimeMinutes = true` com o valor já calculado — nenhuma chamada TMDB extra. `POST
    /contents/reference` direto (sem passar por `DiaryEntryServiceImpl`), e o próprio `POST /diary`
    individual quando a temporada retornada pelo TMDB ainda não tem o `runtime` daquele episódio
    específico (episódio anunciado mas ainda sem dados completos), passam `trustedRuntimeMinutes =
    false`; nesse caso `ContentServiceImpl` faz uma chamada nova `TmdbClient.getEpisodeFullDetails`
    (cacheada, então só custa de verdade na primeira vez que aquele episódio específico é referenciado
    por qualquer usuário) — que, como efeito colateral, também verifica que aquele número de episódio
    realmente existe na temporada (`NotFoundException` se não existir), fechando um gap que antes só
    verificava a série-mãe. `genres`/`releaseYear`/`countries` continuam não aceitos em `EPISODE`
    (rejeitado com `400`) — resolvidos pelo `Content` tipo `SERIES` do mesmo `seriesTmdbId`, nunca
    próprios do episódio.
  - **`SEASON`**: nenhum dos quatro campos se aplica — continuam rejeitados com `400` se enviados
    (`SEASON` não tem duração/gênero/ano/país próprio no TMDB).
  - **Referência já existente com o campo faltando é preenchida best-effort** (`backfillMissingTmdbMetadata`)
    — se um `Content` `MOVIE`/`SERIES` já existente ainda não tem `genres`/`releaseYear`/`countries`
    (ou `runtimeMinutes`, pra `MOVIE`), ou um `EPISODE` ainda não tem `runtimeMinutes`, qualquer chamada
    posterior de `getOrCreateReference` pra essa mesma chave natural tenta buscar e preencher — mas
    silenciosamente ignora falha do TMDB (indisponibilidade) em vez de propagar erro, já que isso nunca
    deveria bloquear a ação que disparou a chamada (logar um diário, adicionar a uma lista, etc.) só
    porque um backfill de metadata deu errado.
  - **Backfill da série-pai é serializado pela linha atual** (`reconcileMissingSeriesMetadata`): a
    rotina abre uma transação própria, bloqueia e relê a referência `SERIES` com
    `ContentRepository.findByIdForUpdate`, e só então decide quais campos ainda estão vazios. Uma
    resposta TMDB baseada numa leitura anterior não sobrescreve gêneros, ano ou países preenchidos
    por uma chamada concorrente.
  - **`ContentDetailsServiceImpl` também preenche runtime unitário ausente**: ao montar detalhes de
    `MOVIE` ou `EPISODE`, um `runtime` não-nulo do TMDB é salvo quando `Content.runtimeMinutes` ainda
    está nulo. Um runtime unitário já existente não é sobrescrito; o agregado de `SERIES` segue a
    regra mutável própria de `totalRuntimeMinutes`.
  - `normalizeGenres`/`normalizeCountries` (trim + ordenação alfabética, `countries` também maiúsculo)
    seguem aplicados ao valor derivado do TMDB antes de salvar, mesmo motivo de antes (evitar
    falso-conflito por ordem de lista).
- **Posse das flags de finale: risco aceito, não construída proteção dedicada.** Qualquer usuário
  autenticado pode setar `isSeasonFinale`/`isSeriesFinale` via `POST /contents/reference` (direto ou
  embutido em `POST /diary`), sem verificação nem registro de quem criou a referência. Decisão
  consciente (2026-08-17): não rastrear autor nem restringir quem pode setar — não há hoje superfície de
  moderação (`Comment`/`Like`/papel de admin são fases futuras) que consumiria essa informação, e a
  flag não é um alvo com incentivo real de má-fé (não beneficia quem a define errado). O caso legítimo
  mais comum (conteúdo "cresceu" — temporada/série ganhou episódio/temporada extra) já é coberto pelas
  duas vias de transferência acima; um valor genuinamente errado colado na primeira referência continua
  sem correção, mesma limitação já aceita para qualquer campo client-supplied de `Content`.
- **Estatísticas agregadas de um conteúdo (`GET /contents/{contentId}/stats`, `GET /contents/stats`)
  só somam `DiaryEntry` de usuários com perfil público** (`ContentStatsServiceImpl.getStatsBatch`,
  `DiaryEntryRepository.findContentStatsByContentIdIn`, filtro `d.user.isProfilePublic = true`) —
  decisão deliberada: diferente da visibilidade linha-a-linha usada em `GET /contents/{contentId}/reviews`
  (dono, público, ou seguidor aceito — ver regra em DiaryEntry), uma métrica agregada e anônima
  (`averageScore`/`playsCount`/`reviewsCount`) não tem um único "dono" contra quem checar "o viewer
  segue com status aceito", então a saída mais conservadora é excluir perfis privados inteiramente da
  soma, em vez de vazar sua contribuição num número agregado. `commentsCount` não sofre esse filtro —
  `Comment` não tem visibilidade própria. Um `contentId` sem nenhuma `DiaryEntry`/`Comment` (nunca
  referenciado, ou só referenciado por perfis privados) devolve `averageScore = null` e os três
  contadores em `0`, nunca `404` — mesmo idempotente-por-ausência-de-dado usado em outras leituras
  agregadas deste projeto. `GET /contents/stats` (batch) devolve um item por id pedido, na mesma
  ordem do parâmetro `ids`, com o mesmo default zerado pra qualquer id sem estatística — capado em
  100 ids por chamada (`ContentStatsServiceImpl.MAX_BATCH_IDS`), `400` acima disso.
- **`GET /contents/{contentId}/details`/`GET /contents/details` proxyam o TMDB pelo backend — o
  cliente nunca chama o TMDB direto** (`ContentDetailsServiceImpl`, decisão de 2026-08-30): resolve
  `tmdbId` (MOVIE/SERIES) ou `seriesTmdbId`+`seasonNumber`(+`episodeNumber`) (SEASON/EPISODE) do
  `Content`, chama `TmdbClient.getMovieFullDetails`/`getTvFullDetails`/`getSeasonFullDetails`/
  `getEpisodeFullDetails` (cada um 1 única chamada HTTP, usando `append_to_response` do TMDB pra
  trazer `credits`/`aggregate_credits`, `watch/providers` e `alternative_titles` — MOVIE/SERIES —
  ou `aggregate_credits`+`watch/providers` — SEASON (2026-08-31: `aggregate_credits` também
  existe por temporada no TMDB, não só no nível da série — ver abaixo) — junto do corpo base, em
  vez de N chamadas separadas), cacheado via
  Caffeine diretamente em `TmdbClient` (`TmdbClient.cachedLookup`, TTL
  `app.tmdb.details-cache-ttl-hours` — não é mais `@Cacheable`/`CacheManager` do Spring desde
  2026-09-04, ver os dois bullets logo abaixo). Motivo: a
  `api-key` do TMDB nunca deveria estar embutida no cliente (extraível de um bundle web ou
  engenharia reversa de app); ver `docs/context/tmdb-proxy-design.md`.
  - **As rotas de seleção de pôsteres e backdrops também proxyam o TMDB sem criar `Content`**
    (`ContentImagesServiceImpl`): `GET /contents/selection/{type}/{tmdbId}/posters` e `/backdrops`
    aceitam apenas `MOVIE`/`SERIES` e ID positivo, usam `/movie/{id}/images` ou `/tv/{id}/images`
    e retornam somente a lista solicitada, preservando variantes e ordem do TMDB. O query param
    opcional `include_image_language` é encaminhado ao TMDB e participa da chave de cache; aceita
    códigos separados por vírgula, incluindo `null` para imagens sem idioma.
    Os itens preservam o `file_path` cru do TMDB, sem host ou tamanho. Uma única entrada combinada cacheia `posters` e
    `backdrops` por tipo e ID (`movie|{tmdbId}` / `tv|{tmdbId}`), com TTL de
    `app.tmdb.details-cache-ttl-hours` e tamanho máximo de
    `app.tmdb.details-cache-maximum-size`; a entrada também participa da alocação de orçamento
    ponderado.
    Coleção ausente retorna lista vazia, entradas nulas ou sem `filePath` são omitidas, TMDB 404
    vira `NotFoundException` e indisponibilidade vira `502`. As rotas autenticadas compartilham
    o rate limit de seleção por usuário.
  - **Chave de cache é `(tipo, tmdbId|seriesTmdbId+seasonNumber+episodeNumber, language)` —
    `region` nunca entra na chave.** O TMDB devolve `watch/providers`/`alternative_titles` com
    todas as regiões numa resposta só; o backend filtra pela `preferredRegion` do usuário **depois**
    de ler o cache, então usuários com regiões diferentes e mesmo idioma compartilham a mesma
    entrada — só falha do TMDB (`Optional.empty()`) não é cacheada, pra não travar um erro
    transitório até o TTL expirar.
  - **SEASON/EPISODE reaproveitam gêneros/países/criadores da `SERIES` do mesmo `seriesTmdbId`**
    (chamada extra a `getTvFullDetails`, também cacheada e compartilhada entre todas as
    temporadas/episódios daquela série) — TMDB não tem esses dados por temporada/episódio, mesmo
    padrão que `Content.genres`/`countries` já usa pra `EPISODE` (ver acima). **Elenco (`cast`) é a
    exceção**: SEASON usa o `aggregate_credits` da própria temporada (não da série — ver campo
    `episodeCount` abaixo), só EPISODE reaproveita o `aggregate_credits` da SERIES (TMDB não expõe
    `aggregate_credits` no nível de episódio).
  - **`CastMemberDTO.episodeCount` (adicionado 2026-08-31, a pedido do usuário) mostra em quantos
    episódios aquela pessoa aparece, com escopo diferente por tela** — na tela de Série
    (`aggregate_credits` da SERIES) é o total na série inteira (`TmdbAggregateCastMember.
    totalEpisodeCount`, campo `total_episode_count` do TMDB); na tela de Temporada
    (`aggregate_credits` da própria SEASON, adicionado ao `append_to_response` de
    `getSeasonFullDetails`) é só nessa temporada — **sem nenhuma chamada TMDB extra**, já que o
    TMDB expõe `aggregate_credits` por temporada com `episode_count` já reescopado pra ela; não
    precisou (e não usa) a alternativa mais cara de buscar créditos episódio por episódio. `null`
    em MOVIE (`castFromCredits`, sem conceito de episódio) e nos `guestStars` de EPISODE (convidado
    já é implicitamente daquele único episódio). `CastMemberDTO` também ganhou `id` (TMDB person
    id, já existia em `TmdbCastMember`/`TmdbAggregateCastMember`/`TmdbGuestStar`, só não estava
    mapeado) em todos os quatro pontos de montagem de elenco (`castFromCredits`,
    `castFromAggregateCredits`, `guestStars`).
  - **`runtimeMinutes`/`totalRuntimeMinutes`/`numberOfEpisodes`/`creators`/`guestStars` de SEASON
    são calculados sem nenhuma chamada TMDB extra** (adicionado 2026-08-31, a pedido do usuário) —
    `buildSeasonDetails` já busca `season.episodes()` (corpo base de
    `GET /tv/{id}/season/{n}`) e a `SERIES` completa (pra genres/countries/cast fallback), então:
    `runtimeMinutes` (média) e `totalRuntimeMinutes` (soma) reaproveitam os mesmos helpers
    `averageRuntime`/`totalRuntimeMinutes` já usados em SERIES, só que aplicados aos runtimes dos
    episódios daquela única temporada (`ContentDetailsServiceImpl.runtimesOf`); `numberOfEpisodes`
    é só `season.episodes().size()` — ao contrário do `numberOfEpisodes` de SERIES (passthrough do
    `number_of_episodes` do TMDB), esse sempre inclui episódio ainda não exibido, já que é uma
    contagem de lista, não um filtro por data (ver `seasons[].airedEpisodeCount` pra isso);
    `creators` reaproveita `series.createdBy()`, já buscado no mesmo request.
  - **`guestStars` de SEASON agrega os `guest_stars` de cada episódio dentro de
    `episodes[]` — TMDB embute isso no corpo de `GET /tv/{id}/season/{n}` sem precisar de
    `append_to_response` nem chamada por episódio** (`ContentDetailsServiceImpl.seasonGuestStars`,
    2026-08-31) — diferente de `aggregate_credits` (que só cobre elenco regular), o TMDB já devolve
    `guest_stars` por episódio dentro da própria resposta de temporada. Deduplicado por
    `TmdbGuestStar.id`: a mesma pessoa aparecendo em mais de um episódio daquela temporada vira uma
    única entrada em `guestStars`, com `CastMemberDTO.episodeCount` contando em quantos episódios
    da temporada ela apareceu e `character`/`profilePath` vindos da primeira aparição encontrada
    (ordem de `episodes[]`). **`guestStars` de SERIES continua sempre vazio** — TMDB só expõe
    `guest_stars` por episódio; agregar pra série inteira exigiria uma chamada TMDB extra por
    episódio de cada temporada (N+1), contra o orçamento de 1 chamada por temporada que
    `fetchAllSeasonsInParallel` já paga pra `totalRuntimeMinutes`/`recentEpisodes` — o usuário
    confirmou explicitamente que SERIES não precisa desse campo.
  - **Cadeia de fallback de título** (`ContentDetailsServiceImpl.resolveMovieTitle`/
    `resolveTvTitle`, só MOVIE/SERIES): título traduzido pro `preferredLanguage` do usuário → se
    vazio, título alternativo do TMDB (`alternative_titles`, já vem junto no mesmo
    `append_to_response`) cujo `iso_3166_1` bate com a `preferredRegion` do usuário → se nenhum
    bater, `original_title`/`original_name`. SEASON/EPISODE não têm essa cadeia — TMDB não tem
    `alternative_titles` pra esses tipos.
  - **TMDB indisponível vira `502`, não `500` nem resposta parcial** (`TmdbUnavailableException` →
    `GlobalExceptionHandler`) — só depois de `TmdbClient` já ter tentado a chamada duas vezes
    (retry existente).
  - **O agregado de runtime e os campos de detalhes têm cargas de temporadas distintas** —
    `SeriesRuntimeAggregateServiceImpl` reutiliza um baseline persistido completo e válido para
    `totalRuntimeMinutes`/`runtimeMinutes`, sem reconciliação de temporadas. Quando a reconciliação é
    necessária, busca as temporadas regulares em paralelo pelo `ExecutorService` dedicado de 8 threads
    (`TmdbCacheConfig.tmdbSeasonFetchExecutor`) e devolve essas mesmas respostas para
    `ContentDetailsServiceImpl`, que as reutiliza ao montar `seasons` e `recentEpisodes`. Mesmo com
    baseline reutilizado, a resposta de detalhes ainda pode buscar temporadas para esses campos de
    apresentação; quando a série está terminal, essa carga exclusiva dos detalhes fica limitada às
    duas temporadas de maior número (`latestSeasons`). Para uma série não terminal, os detalhes podem
    buscar as temporadas regulares listadas pelo TMDB. Essas cargas de detalhes não significam uma nova
    reconciliação do agregado.
    `totalRuntimeMinutes` soma `episodes[].runtime` das temporadas regulares carregadas (episódio sem
    `runtime` conhecido fica fora da soma, `null` se nenhum episódio da série tiver `runtime` conhecido).
    `recentEpisodes` pega os episódios com `airDate` já passado (nunca um episódio futuro/ainda não
    lançado), ordena do mais recente pro mais antigo e corta em 3, reutilizando as respostas de
    temporada já carregadas para os detalhes.
    A ordenação usa `airDate` como chave primária e `seasonNumber`/`episodeNumber` (ambos
    decrescentes) como desempate (`ContentDetailsServiceImpl.recentlyAiredEpisodes`, fix
    2026-09-02) — sem esse desempate, uma temporada que lança todos os episódios no mesmo dia
    ficava com empate total em `airDate`, e como `Stream.sorted` é estável, o desempate caía pra
    ordem de chegada do `flatMap` (episódios em ordem crescente dentro da temporada), fazendo o
    corte em 3 devolver os *primeiros* episódios daquela leva em vez dos *últimos* — o oposto do
    que "mais recente" deveria significar num empate de data.
    **Temporada 0 (Specials) do TMDB é excluída antes mesmo de ser buscada**
    (`fetchAllSeasonsInParallel` filtra `seasonNumber == 0` de `details.seasons()` antes de disparar
    as chamadas paralelas — fix 2026-08-31) — episódios especiais/bônus não contam pra
    `totalRuntimeMinutes`/`runtimeMinutes` (runtime atípico distorceria soma/média) nem aparecem em
    `recentEpisodes` (não são "próximo episódio da série" no sentido que a tela quer). A temporada 0
    continua listada normalmente em `seasons` (`seasonSummaries`, que lê `details.seasons()` sem
    esse filtro) e continua acessível via `GET /contents/{seasonContentId}/details` direto — só fica
    de fora dos agregados calculados a partir de `allSeasons`.
  - **`numberOfSeasons`/`numberOfEpisodes` (só SERIES) são passthrough direto de
    `number_of_seasons`/`number_of_episodes` do `/tv/{id}` do TMDB** (adicionados 2026-08-31) — sem
    chamada extra, o TMDB já devolve os dois contadores no corpo base. Ao contrário de
    `totalRuntimeMinutes`/`runtimeMinutes`/`recentEpisodes` (calculados por este backend a partir de
    `allSeasons`, que exclui a temporada 0), esses dois campos refletem a contagem que o próprio
    TMDB mantém — inclui a temporada 0 se a série tiver especiais, já que o TMDB não distingue
    "Specials" ao contar `number_of_seasons`/`number_of_episodes`.
  - **`seasons[].airedEpisodeCount` (só SERIES) é a contagem certa pra montar
    `finaleEpisodeNumber`/`seasonFinaleEpisodeNumbers` de `POST /diary/bulk` sem incluir episódio
    futuro** (adicionado 2026-08-31, a pedido do usuário ao notar que o fluxo sugerido de "marcar
    série inteira como assistida" não podia incluir episódios ainda não lançados) —
    `seasonSummaries` agora recebe `allSeasons` (mesmos dados de episódio já buscados pra
    `totalRuntimeMinutes`/`recentEpisodes`) e calcula, por temporada, quantos episódios têm
    `airDate <= hoje` (`ContentDetailsServiceImpl.airedEpisodeCount`). Diferente de
    `episodeCount` (contagem crua do TMDB, que inclui episódio agendado/ainda não exibido numa
    temporada em exibição), `airedEpisodeCount` nunca conta episódio futuro. `POST /diary/bulk` em
    si **não valida datas** (mesmo padrão de `DiaryEntryUpdate.watchedDate` — validação de data
    contra dado do TMDB é sempre responsabilidade do cliente, nunca do servidor); esse campo existe
    justamente pra dar ao cliente o número certo sem precisar buscar cada temporada separadamente.
    `null` quando a busca daquela temporada específica falhou no TMDB (`fetchAllSeasonsInParallel`
    descarta silenciosamente season que falhou) — nesse caso o cliente não deve assumir `0`, e sim
    tratar como indisponível. Nota: marcar como assistido até o último episódio já lançado de uma
    temporada ainda em exibição força esse episódio a virar `isSeasonFinale`/`isSeriesFinale`
    (bulk sempre trata o último episódio informado assim) mesmo a temporada não tendo realmente
    terminado — recuperável depois porque a flag de finale só transfere pra frente (ver acima), mas
    o cliente deve evitar oferecer "marcar série inteira" pra séries com status TMDB "em exibição"
    sem deixar claro que vai precisar logar os episódios novos manualmente quando saírem.
  - **`runtimeMinutes` de SERIES (média por episódio) é calculado a partir dos mesmos
    `episodes[].runtime` de `totalRuntimeMinutes`, não do campo `episode_run_time` de `/tv/{id}`**
    (fix 2026-08-31) — `episode_run_time` é um campo legado do TMDB que a API praticamente nunca
    mais popula, então usá-lo direto deixava `runtimeMinutes` sempre `null` pra toda série. O
    `SeriesRuntimeAggregateService` reutiliza a média persistida quando o baseline ainda é válido;
    quando reconcilia, calcula total e média da mesma lista de runtimes e entrega as temporadas já
    carregadas ao serviço de detalhes. A carga adicional que detalhes fizer para `seasons` ou
    `recentEpisodes` continua sendo independente da reconciliação do agregado. `runtimeMinutes` fica
    `null` pela mesma regra de `totalRuntimeMinutes` quando nenhum episódio tem runtime conhecido.
  - **Histórico (superado em 2026-09-04, ver abaixo): `unless` do `@Cacheable` usava `#result ==
    null`, não `#result.isEmpty()`** — bug real encontrado em teste manual (2026-08-30): pra método
    que retornava `Optional<T>`, o Spring Cache **desembrulha o `Optional` antes de avaliar
    `key`/`unless`/`condition`** — `#result` dentro do SpEL já era o `T` puro (ou `null` quando o
    método devolvia `Optional.empty()`), nunca o `Optional` em si. `unless = "#result.isEmpty()"`
    quebrava com `SpelEvaluationException` porque `T` não tem método `isEmpty()`. Nenhum teste
    unitário pegava isso porque `@Cacheable` só é tecido via proxy AOP com contexto Spring de
    verdade — `ContentDetailsServiceImplTest`/`TmdbClientTest` chamam `new TmdbClient(...)` direto
    (sem contexto) e `ContentControllerIntegrationTest` substitui o bean inteiro via
    `@MockitoBean`, então nenhum dos dois exercitava o interceptor de cache real.
    `TmdbClientCachingTest` foi criado pra subir um contexto Spring mínimo com `TmdbCacheConfig`
    real + `TmdbClient` real + `MockRestServiceServer` ligado no `RestClient.Builder` antes do bean
    ser construído (`@DependsOn`), pra cobrir exatamente essa classe de bug — continua existindo
    com esse mesmo papel depois de 2026-09-04, só que exercitando o cache do Caffeine chamado
    diretamente em vez do proxy `@Cacheable` (que não existe mais nessas 4 chamadas).
  - **`@Cacheable`/`CacheManager` do Spring foram removidos das 4 chamadas de detalhes do TMDB —
    substituídos por `com.github.benmanes.caffeine.cache.Cache<String, TmdbLookupResult<X>>`
    injetado direto em `TmdbClient` (2026-09-04)** — motivado por uma auditoria de performance que
    apontou cache stampede (duas requisições concorrentes pra mesma chave ainda fria disparavam
    duas chamadas reais ao TMDB) e propôs `sync = true` como correção. Testado na prática: Spring
    recusa em runtime com `IllegalStateException: A sync=true operation does not support the
    unless attribute` — as 4 chamadas dependem de `unless = "#result.isUnavailable()"` (regra de
    2026-09-03 que impede cachear uma indisponibilidade transitória do TMDB por 24h) e as duas
    opções são mutuamente exclusivas no Spring Cache. Solução: `TmdbClient.cachedLookup` usa
    `Cache.get(key, mappingFunction)` do Caffeine, que já é atômico por chave (mesma proteção que
    `sync = true` daria) e permite retornar `null` da função de carga pra sinalizar "não cachear" —
    usado exatamente pro caso `isUnavailable()`, preservando a regra de 2026-09-03 sem precisar do
    `unless` do Spring. As 4 chaves de cache (`tmdbId|idioma`, `seriesTmdbId|seasonNumber|idioma`,
    etc.) e o TTL (`app.tmdb.details-cache-ttl-hours`, injetado via 4 `@Bean` em `TmdbCacheConfig`,
    um por tipo) não mudaram. `@EnableCaching` removido — não sobrou nenhum outro uso de cache do
    Spring no projeto.
  - Capado em 100 ids por chamada em `GET /contents/details`, mesmo limite/mensagem de
    `GET /contents/stats` (`ContentDetailsServiceImpl.MAX_BATCH_IDS`).
  - **`crew` é filtrado por uma lista fixa de jobs, não o crew inteiro do TMDB**
    (`ContentDetailsServiceImpl.ALLOWED_CREW_JOBS`, adicionado 2026-09-01, a pedido do usuário):
    `Director`, `Screenplay`, `Executive Producer`, `Production Manager`, `First Assistant Director`,
    `Director of Photography`, `Supervising Art Director` — strings exatas do campo `job` do TMDB.
    Pessoa sem nenhum job dessa lista não aparece em `crew`. MOVIE lê `credits.crew` (1 linha por
    job no TMDB — agrupado por `id`, jobs batidos juntados numa lista por pessoa,
    `ContentDetailsServiceImpl.crewFromCredits`); SERIES lê `aggregate_credits.crew` (já vem com
    `jobs[]` por pessoa no TMDB, só filtra os que batem, descarta a pessoa se nenhum bater,
    `crewFromAggregateCredits`). Um registro por pessoa em ambos os casos, nunca um por job —
    decisão deliberada pra não duplicar `id`/`name`/`profilePath` de quem tem múltiplos jobs
    filtrados (ex: Director e Executive Producer na mesma pessoa).
  - **`budget`/`revenue` só existem em MOVIE — o endpoint `/tv/{id}` do TMDB não retorna esses
    campos** (confirmado com o usuário 2026-09-01) — ficam sempre `null` em SERIES/SEASON/EPISODE.
    Em MOVIE, `0` do TMDB é tratado como "não informado" e vira `null`
    (`ContentDetailsServiceImpl.nullIfZero`) — convenção do próprio TMDB, não um filme que
    literalmente arrecadou/custou `$0`.
  - **`productionCompanies`/`crew`/`videos` de SEASON/EPISODE são herdados da `SERIES` do mesmo
    `seriesTmdbId`, mesmo padrão já usado por `genres`/`countries`/`creators`** — sem chamada TMDB
    extra, reaproveitam o mesmo `TmdbTvFullDetails` já buscado pra esses outros campos.
  - **`videos` é filtrado a `site=YouTube`, sem filtro de `type`/`official`** (revisado 2026-09-02 —
    antes devolvia todo `videos.results` do TMDB sem filtro nenhum; decisão revertida porque o app só
    tem suporte a tocar vídeo do YouTube) — `ContentDetailsServiceImpl.videos` descarta qualquer
    resultado cujo `site` não seja `YouTube` (ex. Vimeo) antes de mapear; dentro do que sobra, o
    cliente ainda decide o que exibir entre trailers/teasers/clipes etc. `url` é montado no backend
    (`https://www.youtube.com/watch?v={key}`) pra o cliente não precisar remontar a URL a partir de
    `key`; `site` continua no DTO (sempre `"YouTube"` agora) por compatibilidade, mas deixou de ser
    informativo. `publishedAt` usa `Instant` (não `LocalDate` como `releaseDate`/`airDate`) porque o
    TMDB retorna timestamp completo, não só data.
  - **`videos`/`credits`/`aggregate_credits` continuam custando 1 única chamada HTTP por
    MOVIE/SERIES** — `videos` foi só mais um valor em `append_to_response` de `getMovieFullDetails`/
    `getTvFullDetails` (já existentes), e `crew` já vinha embutido nas respostas de `credits`/
    `aggregate_credits` que o backend já buscava — só não estava mapeado nos DTOs antes de
    2026-09-01.
- **Os quatro campos de runtime agregado e o timestamp de verificação de `SERIES` são
  mantidos exclusivamente pelo backend, fora do pipeline de metadado client-verificado descrito
  acima** — `totalRuntimeMinutes`, `runtimeMinutesEpisodeCount`, `runtimeReportedEpisodeCount` e
  `runtimeAggregateVerifiedAt` não fazem parte de `ContentRefCreationDTO` e não são aceitos do cliente.
  `runtimeMinutes` continua presente nesse DTO para carregar runtimes unitários verificados em fluxos
  não agregados de `MOVIE`/`EPISODE`; para `SERIES`, o valor persistido é a média do agregado e também
  é mantido pelo backend. `totalRuntimeMinutes` é a soma dos runtimes conhecidos dos episódios
  regulares; `runtimeMinutes` é a média desses episódios, persistida junto do agregado e arredondada de
  `totalRuntimeMinutes / runtimeMinutesEpisodeCount`; `runtimeMinutesEpisodeCount` é o denominador,
  contando somente episódios cujo runtime o TMDB informou; `runtimeReportedEpisodeCount` é a soma de
  `episodeCount` dos resumos de temporadas regulares, quando todas essas contagens estão disponíveis,
  e serve para comparar se o catálogo mudou, não para calcular a média. `runtimeAggregateVerifiedAt`
  registra quando a última reconciliação completa foi publicada; um incremento isolado de tracking não
  atualiza esse timestamp. Episódios sem runtime conhecido ficam fora da soma e da média.
  `totalRuntimeMinutes` é exposto em `ContentRefDTO` quando o agregado persistido está disponível; os contadores
  e o timestamp de verificação permanecem internos ao backend.
  - **O baseline persistido é reutilizado somente quando está completo e válido** — exige total,
  contador conhecido, contador reportado e timestamp; o timestamp deve estar dentro da janela de
  168 horas e o contador reportado fresco das temporadas regulares deve ser igual ao persistido.
  Baseline ausente, vencido, com contador reportado nulo ou com contagem divergente exige
  reconciliação completa. A reconciliação busca as temporadas regulares em paralelo e só publica
  total, média, contadores e novo timestamp quando todas as temporadas esperadas foram carregadas e
  existe ao menos um runtime conhecido. Falha de carga não substitui um baseline válido por dados
  parciais; sem baseline válido, os valores permanecem nulos quando não há runtime conhecido.
  - **A temporada `0` (Specials) fica fora do agregado** — é removida antes da busca das temporadas
  e não contribui para `totalRuntimeMinutes`, `runtimeMinutes` ou qualquer um dos contadores do
  agregado. Ela continua disponível na lista de temporadas e no detalhe direto da temporada.
  - **O tracking incremental é serializado e idempotente por série** — o runtime do episódio é
    buscado antes do lock, e a atualização ocorre em transação nova com `Content` carregado por
    `findByIdForUpdate`. O incremento só é aplicado quando existe baseline e a contagem reportada
    fresca é exatamente a anterior mais um; contagem repetida ou antiga não grava novamente. Uma
    lacuna na contagem dispara reconciliação completa, enquanto um episódio sem runtime conhecido
    preserva o baseline existente. Eventos `NEW_EPISODE` sem coordenadas completas ou sem contagem
    reportada também seguem pela reconciliação completa.
  - **Reconciliação completa ao virar terminal**: na transição de um status não-terminal pra
    `Ended`/`Canceled` (comparando o `lastKnownStatus` anterior, capturado como `String` antes de
    `saveSeriesState` mutar o mesmo objeto `TrackedContentState`), a soma é refeita do zero a partir
    de todas as temporadas e substitui o valor acumulado incrementalmente — corrige qualquer drift
    de um episódio cujo runtime foi revisado retroativamente no TMDB antes do valor virar definitivo.
  - **Nota de implementação (bug real encontrado durante o desenvolvimento):** `saveSeriesState` muta
    o mesmo objeto `TrackedContentState` recebido como "estado anterior" (chama `setLastKnownStatus`
    nele). Guardar uma referência a esse objeto para comparar "status anterior vs. status fresco"
    *depois* de `saveSeriesState` já ter rodado sempre compara o status fresco contra ele mesmo — o
    `previousStatus` precisa ser lido e copiado pra uma `String` **antes** de `saveSeriesState` ser
    chamado.

## UserContentPoster

- **O pôster customizado canônico é escopado por usuário e `Content`** (`UserContentPosterServiceImpl.upsert`):
  o controller usa exclusivamente o principal autenticado, o service confirma que o `Content` existe e o
  banco garante uma única linha por `(user_id, content_id)`. Assim, nenhuma rota permite a um usuário criar
  ou substituir o override de outra conta. Os antigos campos de diário, Top5 e item de lista não são fonte
  persistida em runtime: quando presentes nas requisições, são apenas atalhos para esse mesmo upsert.
- **A validação do caminho do poster é compartilhada em DTO e service** (`TmdbPosterPathPolicy`,
  `TmdbPosterPathValidator` e `UserContentPosterServiceImpl.validatePosterPath`): máximo de 2048 caracteres,
  começa com uma única barra, exige nome de arquivo, e rejeita `//`, espaços e caracteres de controle, `?`, `#`, barras invertidas e
  segmentos de diretório `.`/`..`. O service repete a validação, portanto chamadas diretas não contornam o
  controller; o CHECK do banco exige caminho iniciado por `/`, sem `//` inicial e não vazio. V97 converte os
  URLs TMDB w342 já armazenados em caminhos, normaliza barras iniciais extras e remove overrides cujo sufixo
  não contém nome de arquivo. Leituras ignoram outros paths legados que falham nessa política e devolvem `null` para o fallback TMDB; esses registros permanecem armazenados. A tabela de auditoria histórica de V58 permanece inalterada.
- **Upsert substitui a linha existente e delete é idempotente** (`UserContentPosterRepository.upsert` e
  `UserContentPosterServiceImpl.delete`). O delete não valida o `Content` nem exige uma linha prévia; quando
  ela deixa de existir, `customPosterUrl` fica nulo e o cliente usa o fallback do pôster TMDB. Lookups em
  lote retornam mapa vazio para coleções vazias e não executam uma query `IN` vazia.
- **A leitura preserva o dono do contexto, não o viewer** (`DiaryEntryServiceImpl`,
  `Top5EntryServiceImpl`, `UserListItemServiceImpl`, `UserListServiceImpl`, `SummaryServiceImpl` e
  `SeriesProgressAssembler`): nas páginas de perfil, o par consultado é `(dono do perfil, Content)`;
  em `GET /contents/{contentId}/reviews`, cada review usa `(autor da review, Content)`. A autorização e a
  visibilidade do recurso são verificadas antes dessa montagem, de modo que o lookup nunca amplia acesso
  ao perfil ou à review.
- **Apagar a fonte que originou a escrita não remove o override**: deletar uma `DiaryEntry`, `Top5Entry`
  ou `UserListItem` não toca em `user_content_posters`, pois o pôster pertence ao par usuário/conteúdo.
  Somente `DELETE /users/me/content-posters/{contentId}` ou a cascata de exclusão de `User`/`Content`
  remove o override.

## User / Auth

- **`GET /users/{userId}` segue a regra de visibilidade do perfil** (`UserController.getUserById` passa o
  `viewerId` autenticado para `UserServiceImpl.getUserById`) — perfil público pode ser consultado por qualquer
  usuário autenticado; perfil privado só pode ser consultado pelo próprio dono ou por um seguidor com
  `Follower.status = ACCEPTED`. Uma relação `PENDING` não concede acesso e os demais casos retornam `403`.
  A resposta continua sendo `PublicUserProfileDTO`, sem e-mail.
- **Trocar `email` ou `password` exige `currentPassword`** (`UserServiceImpl.applyPatch` /
  `requireCurrentPassword`) — `400` se `currentPassword` não vier, `401` se vier errada. Trocar
  `username`/`description`/`profilePicture`/`isProfilePublic`/`preferredLanguage`/`preferredRegion`
  não exige senha atual.
- **`preferredLanguage`/`preferredRegion` só são setados via `PATCH /users/me`, nunca em
  `POST /auth/register`** (`UserMapper.postUserDtoToUser` ignora os dois campos; `User` os
  inicializa via `@Builder.Default` como `"en-US"`/`"US"`) — decisão deliberada (2026-08-30): são
  preferência de conta ("configurações"), não campo de cadastro. Usados só por
  `GET /contents/{contentId}/details`/`GET /contents/details` (ver § Content) — `preferredLanguage`
  decide o idioma pedido ao TMDB, `preferredRegion` decide qual linha de `watchProviders`/qual
  título alternativo usar, nunca é enviado como parâmetro pro TMDB.
- **`preferredLanguage`/`preferredRegion` validados em duas camadas: formato (`@Pattern`) e
  existência real do código (`UserServiceImpl.validatePreferredLanguage`/`validatePreferredRegion`,
  contra `java.util.Locale.getISOLanguages()`/`getISOCountries()`, adicionado 2026-09-06 — item 4 de
  `docs/pending/erros-silenciosos-sem-400-2026-09-04.md`)** — o `@Pattern` sozinho só garante o
  formato (`xx-XX`/`XX`), não que o código exista; um valor como `"zz-ZZ"`/`"ZZ"` passava a validação
  e era persistido com `200`. O problema só aparecia depois, num endpoint completamente diferente:
  `ContentDetailsServiceImpl.watchProviders` (ver § Content) não encontrava a região no mapa do TMDB e
  devolvia `List.of()` silenciosamente — o usuário via "nenhum provedor disponível" pra sempre, sem
  indício de que a causa era o código salvo no próprio perfil. Checado só quando o valor muda
  (`patchUserDTO.preferredLanguage() != null && !....equals(user.getPreferredLanguage())`), mesmo
  padrão de todo outro campo de `applyPatch`.
- **Login exige e-mail verificado** (`UserServiceImpl.login`) — credenciais corretas mas
  `isEmailVerified = false` retorna `403` (`Email not verified`), não autentica.
- **Provisionamento de conta de teste é administrativo e opcional** (`AdminTestUserController`,
  `TestUserProvisioningServiceImpl`) — `POST /admin/test-users` só existe com
  `app.auth.test-user-provisioning.enabled=true` (padrão false) e exige role `ADMIN` lida do banco
  mais CSRF válido. Cria um usuário `USER` privado e já verificado com endereço sintético em
  `watchwise.invalid`; o administrador define uma senha forte, persistida apenas como hash. A resposta
  `no-store` não inclui a senha. Repetir a mesma solicitação retorna a conta anterior, permitindo
  recuperar o email caso a primeira resposta se perca; username com cadastro pendente é rejeitado.
  Isso não altera o cadastro público, que mantém a auto-confirmação desativada por padrão em prod. Em
  prod, a rota é habilitada pela variável
  `WATCHWISE_TEST_USER_PROVISIONING_ENABLED=true` e deve ser desligada após o provisionamento.
- **Promoção do primeiro ADMIN usa um segredo temporário** (`AdminBootstrapController`,
  `AdminBootstrapServiceImpl`) — `POST /admin/bootstrap` só é registrado quando
  `WATCHWISE_ADMIN_BOOTSTRAP_TOKEN` contém ao menos 32 caracteres URL-safe. O segredo é comparado em
  tempo constante e a operação é serializada por advisory lock transacional (bloqueio no PostgreSQL)
  para permitir apenas uma promoção, mesmo sob chamadas concorrentes. Só promove uma conta `USER` já
  existente com e-mail verificado, e somente se ainda não houver ADMIN; não cria conta nem confirma
  e-mail. Remover a variável do Heroku após o uso desabilita a rota.
- **Confirmação de e-mail no cadastro depende do perfil** (`EmailConfirmationService.startRegistration`,
  `AuthController.register`) — o padrão e o perfil `prod` mantêm o cadastro pendente até validar o token
  de uso único; token e prova do navegador são guardados como hashes, e a sessão só é emitida após a
  confirmação. No perfil `dev`, `app.auth.registration.auto-confirm=true` cria a conta imediatamente,
  marca o e-mail como verificado, não chama o remetente e retorna `201` com cookies de sessão e CSRF.
  Em prod, `WATCHWISE_REGISTRATION_AUTO_CONFIRM` sobrescreve a propriedade e assume `false` quando ausente.
  Se temporariamente definida como `true`, qualquer cadastro público feito nesse período recebe o mesmo
  tratamento imediato; volte para `false` logo após criar a conta desejada. Com auto-confirmação desligada,
  o fluxo pendente retorna `202`. OAuth continua autenticando somente e-mails já confirmados.
- **Reenvio de confirmação é vinculado à prova do cadastro** (`POST /auth/confirm-email/resend`) — um
  e-mail informado sem a prova correspondente não produz envio e recebe a mesma resposta genérica. O
  token é invalidado/substituído antes de emitir outro; o Resend sender não grava nem registra o token.
- **Recuperação de senha não revela se o e-mail existe** (`PasswordResetService.requestPasswordReset`) —
  a solicitação responde `204` para conta inexistente, não verificada ou existente. Para uma conta
  confirmada, gera token aleatório de uso único, persiste somente SHA-256 e expiração, e envia depois do
  commit. `resetPassword` consome o token sob lock, aplica as mesmas restrições de senha do cadastro,
  incrementa `authVersion` e revoga refresh tokens.
- **Registro/login rejeitam quem já tem sessão válida** (`AuthController.isAuthenticated()`) —
  `POST /auth/register` e `POST /auth/login` devolvem `409` se o `access_token` já é válido, em vez de
  criar uma segunda sessão por cima.
- **A duração da sessão é escolhida no login** (`LoginUserDTO.rememberMe`, `OAuthLoginDTO.rememberMe`,
  `JwtService`, `CookieUtil`): o padrão false emite cookies de navegador, removidos normalmente ao
  encerrar a sessão do navegador; a restauração de sessão do navegador pode restaurá-los. Com true,
  cookies são persistentes e o refresh token tem expiração deslizante de 30 dias, renovada durante uso;
  sem atividade por 30 dias, a sessão expira. Refresh preserva essa opção pela claim assinada; tokens
  antigos sem claim passam para o padrão de sessão de navegador. O access token continua com duração
  curta e o cliente precisa chamar `/auth/refresh` para manter uma sessão ativa.
- **Logout direto e escopo dos cookies** (`AuthController.logout`, `CookieUtil`, `SecurityConfig`) —
  o refresh token é HttpOnly e passa a ter o caminho `/api/v1/auth`, inclusive para logout.
  O login e a renovação expiram o cookie do caminho anterior. Logout devolve `204` e encerra
  a sessão identificada pelo refresh token ou pelo access token autenticado vinculado à sessão.
  O alias anterior aceita o cookie legado. Logout e logout-all expiram o cookie CSRF com `Path=/`.
- **Rotação de refresh token com detecção de reuso** (`RefreshTokenServiceImpl.rotateRefreshToken`) —
  cada `/auth/refresh` marca o refresh token usado como `revoked` e emite um novo par. Se um refresh
  token já marcado como `revoked` for reapresentado (sinal de token roubado/reusado), a resposta é
  `401` **e** `invalidateAllSessions` é chamado pro usuário. A mesma detecção também dispara quando duas
  requisições concorrentes tentam rotacionar o **mesmo** token válido ao mesmo tempo: a coluna `version`
  (lock otimista) faz a segunda `saveAndFlush` falhar com `ObjectOptimisticLockingFailureException`,
  tratada exatamente como reuso — `401` + `invalidateAllSessions` — em vez de deixar as duas chamadas
  emitirem pares de token válidos em paralelo.
- **Renovação devolve a identidade da sessão** (`AuthController.refresh`) — responde
  `200` com o mesmo DTO de `/users/me/session`, emite novos cookies HttpOnly e renova o cookie CSRF.
- **`invalidateAllSessions` também invalida o access token já emitido, não só os refresh tokens**
  (`RefreshTokenServiceImpl.invalidateAllSessions`, `User.sessionsInvalidatedAt`, migration `V16`) —
  além de revogar todos os refresh tokens no banco, grava `sessionsInvalidatedAt = now()` (truncado pro
  segundo, igual à precisão do claim `iat` do JWT) no usuário. `JwtCookieAuthenticationFilter` compara o
  `iat` de todo `access_token` recebido contra esse timestamp: um token emitido **antes ou no mesmo
  segundo** da invalidação é tratado como não-autenticado (empate resolve pra rejeitar — a direção mais
  segura), mesmo ainda dentro da janela de expiração natural de 60 minutos. Chamado tanto por
  `/auth/logout-all` quanto por `updateUser` quando a troca envolve `password`/`email` (ver regra
  abaixo) — nos dois casos, sessões antigas (access **e** refresh) param de funcionar imediatamente, não
  só na próxima renovação.
- **Um `access_token` cujo `userId` não existe mais nunca autentica** (bug corrigido em 2026-08-20 —
  antes, `JwtCookieAuthenticationFilter.isSessionStillValid` tratava `userRepository.findById(userId)`
  vazio como sessão válida, então o token de uma conta já deletada continuava autenticando até expirar
  naturalmente, mesmo sem nenhum `User` por trás do `SecurityContextHolder`). Agora a ausência do
  usuário é tratada com a mesma direção "empate resolve pra rejeitar" já usada na comparação de
  `sessionsInvalidatedAt` logo abaixo — sem usuário, sem sessão válida, ponto.
- **`isSessionStillValid` não carrega mais o `User` inteiro a cada requisição autenticada** (corrigido
  em 2026-08-24) — antes, toda requisição autenticada disparava um `userRepository.findById(userId)`
  completo só pra ler `sessionsInvalidatedAt`. Agora usa `UserRepository.findSessionsInvalidatedAtById`,
  uma projeção fechada (`SessionsInvalidatedAtView`, interface com `getId()` **e**
  `getSessionsInvalidatedAt()`) que seleciona só essa coluna. A projeção inclui `getId()` mesmo sem uso
  algum no filtro — armadilha descoberta ao implementar: com só `getSessionsInvalidatedAt()` na
  interface, uma projeção fechada de uma única coluna anulável faz o Hibernate devolver o valor `null`
  cru (não uma tupla) quando essa coluna é `null` no banco, e o Spring Data não consegue criar o proxy
  da projeção em cima de `null` — então `Optional<SessionsInvalidatedAtView>` virava `Optional.empty()`
  tanto pra "usuário não existe" quanto pra "usuário existe mas nunca invalidou sessões", quebrando
  exatamente a distinção do bullet acima. Selecionar uma segunda coluna sempre não-nula (`id`) força o
  Hibernate a devolver uma tupla de verdade, e o proxy da projeção se forma corretamente mesmo com
  `sessionsInvalidatedAt = null`.
- **Limpeza noturna só apaga tokens de fato expirados, nunca um revogado ainda dentro do prazo**
  (`RefreshTokenRepository.deleteExpired`) — um token revogado continua na tabela até `expiresAt`
  passar, porque a detecção de reuso acima depende da linha revogada ainda existir pra ser encontrada;
  apagar na hora da revogação quebraria essa detecção pra qualquer reuso que aconteça antes da
  expiração natural do token.
- **Login resolve por username antes de e-mail, nunca os dois na mesma consulta**
  (`UserServiceImpl.login`) — `findByUsernameIgnoreCase` primeiro, só cai pra `findByEmailIgnoreCase` se
  não achar. Evita que um identifier que colide com o username de um usuário e o e-mail de outro (nada
  impede registrar um username igual a um e-mail alheio, já que `uq_users_username`/`uq_users_email`
  são constraints independentes) derrube o login com `IncorrectResultSizeDataAccessException` — a
  consulta antiga (`findByUsernameIgnoreCaseOrEmailIgnoreCase`, ainda usada em outros lugares) podia
  casar duas linhas ao mesmo tempo.
- **Trocar `password` ou `email` revoga todas as sessões existentes, access token incluso**
  (`UserServiceImpl.updateUser`) — depois de um `PATCH /users/me` que muda credencial,
  `invalidateAllSessions` é chamado pro próprio usuário; útil tanto pra higiene normal quanto pro caso de
  alguém trocando a senha por suspeita de invasão. Não dispara pra troca de
  `username`/`description`/`profilePicture`/`isProfilePublic`.
- **Tornar o perfil público e o `save` do usuário são atômicos entre si; `invalidateAllSessions` é
  adiado pra depois do commit, nunca chamado de dentro da mesma transação** (`UserServiceImpl.updateUser`)
  — `updateUser` é `@Transactional`, então `applyPatch` chamando
  `followerService.acceptAllPendingFollowRequestsFor` (ao tornar o perfil público) passa a rodar dentro
  da mesma transação do `saveAndFlush(user)` em vez de comitar isoladamente antes dele; se o `save` falhar
  depois (ex.: conflito de unicidade de email/username → `409`), o aceite dos follow requests reverte
  junto, em vez de ficar permanentemente aplicado com a API respondendo erro ao cliente (bug corrigido em
  2026-08-24). **Armadilha descoberta ao implementar isso:** chamar `refreshTokenService.invalidateAllSessions`
  (que abre sua própria transação `REQUIRES_NEW`, ver regra acima) de dentro dessa mesma transação
  travava indefinidamente — a linha do `users` já teria um lock não commitado da transação ambiente
  (do `saveAndFlush`), e a transação `REQUIRES_NEW` do `invalidateAllSessions`, numa conexão física
  diferente, ficava bloqueada esperando esse lock liberar, que só liberaria quando o método retornasse —
  que por sua vez esperava o `invalidateAllSessions` retornar primeiro. Resolvido registrando
  `invalidateAllSessions` como uma `TransactionSynchronization.afterCommit()`
  (`UserServiceImpl.invalidateSessionsAfterCommit`), que só dispara depois que a transação ambiente já
  comitou (lock já liberado) — fora de um contexto transacional real (ex.: chamada direta em teste
  unitário, sem `TransactionSynchronizationManager.isSynchronizationActive()`), cai de volta pra chamada
  síncrona direta, preservando o comportamento observável nos testes de unidade existentes.
- **Busca por username exige texto não-vazio após `trim`, e escapa coringas do LIKE**
  (`UserServiceImpl.getUsersByUsername`) — `"   "` (só espaço) é rejeitado com `400`, não tratado como
  ausente (guard antigo só pegava string literalmente vazia). `%` e `_` no termo de busca são escapados
  antes de entrar na query (`ESCAPE '\\'`), então `?username=%` busca literalmente por um username que
  começa com `%`, não "todo mundo". A busca sempre retorna perfis públicos e privados juntos — não existe
  filtro de visibilidade nela (o único caller, `GET /users`, nunca expôs um parâmetro pra isso).
- **Username exige pelo menos 3 caracteres depois do `trim`, não só na validação bruta do DTO**
  (`UserServiceImpl.validateUsernameLength`, chamado por `saveNewUser` e `applyPatch`) — o `@Size(min=3)`
  do bean validation roda antes do `trim()` do service, então `"  ab  "` (6 caracteres brutos) passava
  ali mas virava `"ab"` (2 caracteres) depois de trimado; agora o service rejeita com `400` qualquer
  username cujo comprimento trimado fique abaixo de 3.
- **`name` é obrigatório no cadastro, mas não é único** (`PostUserDTO`, `UserServiceImpl.saveNewUser` e
  migration `V67__add-name-to-users.sql`) — novos registros precisam enviar um nome de exibição não vazio;
  `username` continua sendo o identificador único. Usuários existentes recebem o próprio username como
  valor inicial durante a migration, e `PATCH /users/me` pode alterar `name` sem alterar username.
- **Deletar conta exige a senha atual, não apenas estar autenticado** (`UserServiceImpl.deleteAccount`).
- **`totalMinutesWatched`/`minutesWatchedLast30Days`/`genreCountsMovies`/`genreCountsSeries`/**
  **`followersCount`/`followingCount`** (`UserServiceImpl.computeProfileStats`, em
  `UserResponseDTO`/`PublicUserProfileDTO`) — os dois primeiros somam `runtimeMinutes` só de
  `DiaryEntry` `MOVIE`/`EPISODE` (conclusões de SERIES/SEASON são projeções sem runtime próprio e não
  são somadas); `genreCountsMovies` (`DiaryEntryRepository.countEntriesByGenreAndUserIdForMovies`) conta cada
  `DiaryEntry` `MOVIE` por gênero, all-time — um rewatch soma de novo. `genreCountsSeries`
  (renomeado de `genreCountsEpisodes` em 2026-09-03; `DiaryEntryRepository.
  countDistinctTitlesByGenreAndUserIdForSeries`) conta `SERIES` distintas **iniciadas** por gênero,
  all-time — não precisa ter sido concluída, mas um rewatch de uma série já iniciada não soma de
  novo; gênero de um `EPISODE` é resolvido via o `Content` `SERIES` do mesmo `seriesTmdbId`. Uma
  `DiaryEntry` logada diretamente sobre um `Content` tipo `SERIES` (via `POST /diary` com
  `content.type=SERIES`, sem passar por episódio nenhum) também conta em `genreCountsSeries`, lendo
  o gênero do próprio `Content` `SERIES`; dedupe entre o log direto e os `EPISODE`s da mesma série
  usa a `tmdbId` da `SERIES`/`seriesTmdbId` do episódio como a mesma chave, então a série nunca é
  contada duas vezes mesmo logada dos dois jeitos. Antes de 2026-09-03, ambos os campos deduplicavam
  por título distinto (um rewatch de filme nunca somava de novo no perfil); a mudança unificou a
  semântica de filme com a já usada por `AllTimeStats`/`MonthInReview`/`YearInReview`/`HomeSummary`
  (ver § Summary abaixo), que já contavam filme por entrada mas ainda contavam série por episódio
  individual em vez de por série iniciada — as duas inconsistências foram corrigidas juntas.
  `followersCount`/`followingCount` (`FollowerRepository.countByFollowedIdAndStatus`/
  `countByFollowerIdAndStatus`) contam só `Follower` com `status = ACCEPTED` — solicitações `PENDING`
  não entram na contagem de nenhum dos dois lados; calculado a cada request, não desnormalizado (mesma
  escolha de `commentsCount` em `UserList`, diferente do `likesCount` desnormalizado de
  `Comment`/`DiaryEntry`/`UserList`). `saveNewUser` pula as consultas (usuário novo não pode ter
  `DiaryEntry` nem `Follower`); os demais métodos que devolvem `UserResponseDTO` computam de verdade.
  `PublicUserDTO` (listas paginadas — seguidores/seguindo/busca) nunca carrega esses campos, só
  `PublicUserProfileDTO` (`GET /users/{userId}`, item único) — evita uma consulta de agregação por item
  de uma página.
- **`totalTheaterVisits`** (`UserServiceImpl.computeProfileStats`, `DiaryEntryRepository.countByUserIdAndWatchedInTheaterTrue`,
  em `UserResponseDTO`/`PublicUserProfileDTO` e também em `AllTimeStatsResponseDTO` — ver § Summary) —
  `COUNT` de `DiaryEntry` do usuário com `watchedInTheater = true`, all-time. Como `watchedInTheater` só
  pode ser setado em `Content` do tipo `MOVIE` (ver § DiaryEntry), a contagem já fica implicitamente
  restrita a filmes sem precisar filtrar por `content.type` explicitamente.
- **Foto e banner são URLs opcionais sem imagem padrão no backend** (`User.profilePicture`,
  `User.banner`, `PostUserDTO`, migration `V96`): quando `profilePicture` é omitido no cadastro, o
  banco e os DTOs preservam null; o frontend escolhe o avatar de fallback. A migration converte o
  valor sentinela legado `https://default-image.png` para null e torna as colunas opcionais. Em
  `PATCH /users/me`, omissão/null preserva o valor atual; não há operação para limpar uma foto já
  cadastrada. Os campos continuam limitados a 2048 caracteres e validados como URL quando presentes.
  Ambos são expostos em `UserResponseDTO`/`PublicUserDTO`/`PublicUserProfileDTO` e Settings.

## Follower

- **Não é possível seguir a si mesmo** (`FollowerServiceImpl.followUser`) — `400` se `followerId == followedId`.
- **Perfil público segue instantaneamente; perfil privado gera solicitação pendente**
  (`FollowerServiceImpl.followUser`): se `isProfilePublic = true` a relação já nasce `ACCEPTED`; se
  `false`, nasce `PENDING` e só vira `ACCEPTED` quando o dono aceitar via
  `POST /users/me/follow-requests/{requesterId}/accept`.
- **`DELETE /users/{userId}/follow` cancela tanto uma solicitação pendente quanto uma relação já aceita**
  (`FollowerServiceImpl.unfollowUser` não filtra por `status`) — é o mesmo endpoint usado tanto para
  desistir de um pedido de seguir quanto para deixar de seguir de fato.
- **Rejeitar uma solicitação a remove**, não deixa em estado "rejeitada" (`rejectFollowRequest` faz
  `delete`, não um update de status) — quem foi rejeitado pode pedir para seguir de novo do zero.
- **`GET /users/me/follow-requests/sent` lista somente pedidos `PENDING` enviados pelo usuário atual**
  (`FollowerServiceImpl.getSentPendingFollowRequests`) — pagina por criação decrescente, projeta apenas
  `PublicUserDTO` e passa os destinatários pelo mesmo filtro de bloqueio das outras listas de relações.
- **Tornar o perfil público aceita em cascata todas as solicitações `PENDING` recebidas**
  (`UserServiceImpl.applyPatch` chama `FollowerService.acceptAllPendingFollowRequestsFor` só na
  transição `false → true` de `isProfilePublic`, nunca quando já era `true`) — sem isso, pedidos feitos
  enquanto o perfil era privado ficariam presos em `PENDING` para sempre, já que só existência de
  solicitação nova nasce `ACCEPTED` direto quando o perfil já é público (regra acima); nada re-avaliava
  as pendentes antigas quando o dono trocava a visibilidade depois.
- **Regra de visibilidade padrão** (repetida em `Follower`, `FollowedPerson`, `Top5Entry`,
  `WatchlistEntry`, `DroppedEntry`, `DiaryEntry` e, desde 2026-08-19, na listagem de `UserList` —
  `GET /users/{userId}/lists`, não em `GET /lists/{listId}`, que checa só a visibilidade da própria
  lista): dados de um usuário só são visíveis para terceiros se o perfil for público **ou** o viewer
  for o próprio dono **ou** o viewer seguir o dono com `status = ACCEPTED`; caso contrário, `403`.
- **`findByFollowedIdAndStatus`/`findByFollowerIdAndStatus` (followers/following) ordenam por
  `createdAt DESC, id DESC`, não só `createdAt DESC`** (`FollowerRepository`, tie-breaker adicionado
  2026-09-06) — ver convenção geral em `CLAUDE.md` → Architecture → Pagination.

## FollowedPerson

- **Seguir/deixar de seguir uma pessoa do TMDB é idempotente** (`FollowedPersonServiceImpl.followPerson`/
  `unfollowPerson`) — seguir quem já é seguido não dá erro (só retorna sem fazer nada), e deixar de
  seguir quem não era seguido também não dá erro. Diferente do `Follower` (seguir usuário duas vezes é
  `409`).
- **`followPerson` verifica a existência da pessoa no TMDB antes de criar a referência** (chama
  `TmdbClient.getPersonDetails` — `/person/{id}`, endpoint leve, sem `append_to_response`, diferente
  de `getPersonCombinedCredits` usado pelo job de tracking — mapeando `NotFound` → `404` e
  `Unavailable` → `502`, adicionado 2026-09-06, item 3 de
  `docs/pending/erros-silenciosos-sem-400-2026-09-04.md`) — antes, `validatePersonTmdbId` só checava
  formato (`\d{1,20}`), então qualquer id numérico bem formado mas inexistente (`"999999999999"`)
  era aceito com `204` como se tivesse funcionado; a única verificação real acontecia dias depois,
  dentro do job agendado (`FollowedPersonTrackingServiceImpl.processPerson`), que ao receber
  `Optional.empty()` (TMDB 404 ou indisponível, indistinguíveis nesse método antigo) simplesmente
  retornava sem log nem notificação — o usuário nunca descobria que seguiu um id inválido. Mesmo
  raciocínio já aplicado a `Content` (`ContentServiceImpl.getOrCreateReference`, 2026-09-03), agora
  replicado aqui. A checagem só roda depois do early-return de idempotência (`existsByUserId
  AndPersonTmdbId`), então re-seguir uma pessoa já seguida nunca paga o custo de uma chamada TMDB
  extra.
- **`personTmdbId` só aceita dígitos, até 20 caracteres** (`FollowedPersonServiceImpl.validatePersonTmdbId`)
  — `400` caso contrário. IDs de pessoa do TMDB são sempre numéricos; a checagem também evita que um
  valor não-numérico mas curto grude permanentemente como "pessoa seguida" e que um valor longo demais
  estoure a coluna `VARCHAR(20)` (que antes virava `500` sem handler).
- **`findByUserId` (`GET /users/{userId}/follow-people`) ordena por `createdAt DESC, id DESC`**
  (`FollowedPersonRepository`, 2026-09-06) — antes era um derived query method sem `ORDER BY` nenhum,
  ordem arbitrária a critério do plano de execução do Postgres. Ver convenção geral em `CLAUDE.md` →
  Architecture → Pagination.

## Top5Entry

- **`type` só aceita `MOVIE` ou `SERIES`** — reforçado em duas camadas: o `@PathVariable` dos endpoints
  já usa `MovieOrSeriesType` (não `ContentType`), então um valor sintaticamente inválido (ex.:
  `movie` minúsculo, ou um enum válido de `ContentType` mas fora do subconjunto, como `SEASON`) já
  falha no binding do Spring com a mensagem de erro correta (`Accepted values: MOVIE, SERIES`, sem
  `SEASON`/`EPISODE` — bug corrigido em 2026-08-20, antes a mensagem genérica de `TypeMismatchException`
  listava as 4 constantes de `ContentType` mesmo esses dois nunca sendo aceitos aqui); `Top5EntryServiceImpl.
  validateType` continua existindo como segunda camada de defesa (o service ainda recebe `ContentType`
  internamente, então protege qualquer chamador direto que não passe pelo controller).
- **Máximo de 5 entradas por usuário+tipo** (`MAX_ENTRIES = 5`).
- **`position` é opcional só enquanto houver menos de 5 entradas** (`resolvePosition`) — nesse caso a
  entrada nova vai para a próxima posição livre (`count + 1`). Com o Top5 já cheio, `position` passa a
  ser obrigatório (`400` se ausente).
- **`position` nunca pode ser maior que a próxima posição livre (`count + 1`)** (`resolvePosition`) —
  inserir além do necessário (ex. `position = 5` com só 1 entrada) é rejeitado com `400` em vez de
  aceito. Sem essa checagem, um insert seguinte sem `position` explícita (auto-atribuída a `count + 1`)
  interpretava a entrada isolada em `position = 5` como "o Top5 está cheio" e apagava a mais antiga
  silenciosamente — a invariante de posições contíguas é o que garante que `shiftUpFrom` só evict a
  posição 5 quando o Top5 de fato tem 5 entradas reais.
- **Inserir numa posição ocupada empurra as posições seguintes uma casa para baixo, e quem estava na
  posição 5 é removido do Top5** (`shiftUpFrom`) — ao
  inserir, a piora de posição das demais entradas é automática e, se o Top5 já está cheio, a última
  entrada é descartada.
- **Remover uma entrada fecha o buraco**: as posições depois da removida são decrementadas em 1
  (`removeEntry`), então o Top5 nunca fica com posições "furadas" (ex.: 1, 2, 4, 5 depois de remover 3).
- **Mesmo conteúdo não pode entrar duas vezes no Top5 do mesmo tipo** (constraint
  `uq_top5_entries_user_id_type_content_id` → `409`).
- **`shiftUpFrom`/`removeEntry` deslocam posição item a item (loop com `save`/`flush` por linha), e essa
  é a implementação certa aqui, não um "jeito ainda não otimizado"** — tentativa deliberada de trocar
  pelo mesmo truque de duas queries em massa (`parkPositionsInRange`/`settleParkedPositions`) usado em
  `WatchlistEntry`/`UserListItem` foi revertida depois de quebrar contra o Postgres real: `top5_entries.
  position` tem `CHECK (position BETWEEN 1 AND 5)` (`ck_top5_entries_position`), e a técnica de
  "estacionar" posições num offset gigante (`position + 1_000_000_000`) viola esse `CHECK` imediatamente,
  mesmo a segunda query corrigindo o valor logo em seguida na mesma transação — Postgres valida `CHECK`
  por linha, não no fim da transação. Diferente de `WatchlistEntry`/`UserListItem`, cujo `position` só
  tem piso (`>= 1`), sem teto, o truque de estacionamento é estruturalmente incompatível com qualquer
  coluna de posição com `CHECK` de teto. Como o Top5 é capado em `MAX_ENTRIES = 5`, o loop nunca passa de
  5 iterações de qualquer forma — não há problema de escala real aqui pra justificar a complexidade extra
  de uma técnica que, além disso, não funciona.
- **Substituição atômica por tipo** (`Top5EntryServiceImpl.replaceEntries`) — o PUT define as posições
  pela ordem de até cinco IDs TMDB distintos. A lista vazia limpa o tipo solicitado. Repetir a mesma
  ordem preserva os IDs das entradas. O pôster é opcional e uma URL informada é armazenada como caminho.
- **`customPosterUrl` em Top5 é um atalho para o override canônico do usuário** — aceito no `POST`
  (`insertEntry`) e no `PATCH /users/me/top5/{type}/{top5EntryId}` (`updateEntry`), ele atualiza
  `UserContentPoster`, não uma coluna da `Top5Entry`. Portanto afeta outros cards do mesmo usuário para
  o mesmo conteúdo e permanece quando a entrada Top5 é removida; `null` no patch continua significando
  "não alterar", e a limpeza explícita usa `DELETE /users/me/content-posters/{contentId}`.
- **`insertEntry` (`POST /users/me/top5/{type}`) é limitado por `RequestThrottler`** (chave
  `top5-action|<userId>`, `app.rate-limit.top5-action`, 20 requisições/5 min por padrão em dev) —
  adicionado em 2026-09-06 fechando o item 5 de `docs/pending/audit-completa-2026-09-04.md`: o método
  chama `ContentService.getOrCreateReference`, o mesmo caminho com custo de verificação/derivação via
  TMDB que já era limitado em `POST /contents/reference`, `POST /diary`/`POST /diary/bulk` e
  `POST /users/me/dropped/{type}/{tmdbId}`, mas ficara sem throttle nenhum aqui, permitindo enumerar
  `tmdbId`s distintos sem limite. `getTop5`/`removeEntry` continuam sem throttle — não chamam
  `getOrCreateReference`, mesmo critério já usado pra decidir quais endpoints de `DroppedEntry` são
  limitados.

## WatchlistEntry

- **Remoção por ID do TMDB** (`WatchlistEntryServiceImpl.removeEntryByTmdbId`) — localiza apenas a
  entrada do usuário autenticado para o tipo informado e reaproveita a compactação de posições.
  A ausência da entrada retorna `204`. O ID da entrada em cards pertence ao usuário autenticado.

- **`type` só aceita `MOVIE` ou `SERIES`** — os endpoints de mutação usam `@PathVariable
  MovieOrSeriesType`, o GET usa o mesmo enum como query parameter opcional, e o erro de binding já
  rejeita `SEASON`/`EPISODE`; `WatchlistEntryServiceImpl.validateType` permanece como segunda camada
  para chamadas diretas ao service.
- **Sem teto de entradas** — diferente do Top5 (máximo 5), a watchlist não tem limite superior; a
  constraint `ck_watchlist_entries_position` só exige `position >= 1`, sem `BETWEEN`.
- **Inserir sempre entra na última posição global** (`WatchlistEntryServiceImpl.insertEntry`) — diferente
  do Top5, o `POST` não aceita `position` no corpo; a entrada nova sempre recebe `countByUserId + 1`,
  contando filmes e séries juntos. Não existe shift nem eviction no insert.
- **A única forma de uma entrada avançar na watchlist é reordenar explicitamente**
  (`WatchlistEntryServiceImpl.moveEntry`, `PATCH /users/me/watchlist/{type}/{watchlistEntryId}`) — move
  a entrada para a `position` informada (deve estar entre `1` e o total global de entradas atuais; pedir
  uma posição além do total é rejeitado com `400`, já que "mover para o fim" não é uma operação válida
  aqui — pra isso, remove e insere de novo). Se `position` for igual à posição atual, não faz nada (não
  salva nem desloca). O `type` da rota valida a entrada, mas não limita o intervalo deslocado.
- **`moveEntry` usa uma posição temporária para nunca colidir com a constraint de posição única**
  (`WatchlistEntryServiceImpl.performMove`) — antes de deslocar qualquer entrada intermediária, a
  entrada sendo movida é salva numa posição temporária (`count + 1`, fora da faixa válida usada por
  qualquer entrada real), liberando seu slot original. A entrada movida só recebe a posição final
  depois que todo o deslocamento intermediário termina.
- **O deslocamento de posições (`moveEntry` e `removeEntry`/`removeEntryIfPresent`) é feito em duas
  queries `UPDATE` em massa via `WatchlistEntryRepository.parkPositionsInRange`/`settleParkedPositions`,
  não num loop item a item** — mesma técnica adotada por `UserListItem` (que também não tem teto de
  itens). Diferente do Top5 (capado em 5 itens, onde o loop continua sendo a implementação certa — ver
  nota em Top5Entry), a watchlist não tem teto de entradas, então um loop salvando uma linha por vez
  custaria `O(itens deslocados)` round-trips numa única requisição. A técnica
  usada (`POSITION_PARK_OFFSET = 1_000_000_000`) desloca todo o intervalo afetado primeiro para um
  espaço de valores (`position + offset`) astronomicamente maior que qualquer posição real possível,
  depois reduz pro valor final (`position - offset + delta`) — como `offset` nunca colide com nenhuma
  posição real, viva ou ainda não processada dentro da mesma instrução, o resultado é correto
  independentemente da ordem interna em que o Postgres processa as linhas da instrução `UPDATE`
  (diferente de um `UPDATE ... SET position = position ± 1` direto sobre o intervalo, que pode disparar
  `duplicate key` dependendo dessa ordem, já que a constraint `uq_watchlist_entries_user_id_position`
  não é `DEFERRABLE`). Remover uma entrada fecha o buraco da mesma forma: as posições depois da removida
  são decrementadas em 1 (`removeEntry`), mesmo comportamento do Top5, só que via essa técnica em massa
  em vez de um loop.
- **Mesmo conteúdo não pode entrar duas vezes na watchlist do mesmo tipo** (constraint
  `uq_watchlist_entries_user_id_type_content_id` → `409`).
- **As opções de gênero da Watchlist refletem a coleção inteira visível** (`WatchlistEntryServiceImpl.getWatchlistView`) — `availableGenres` é distinto sem diferenciar caixa, omite valores nulos/vazios e ignora os filtros da requisição e o recorte da página; `aggregate` continua descrevendo o conjunto filtrado.
- **Conteúdo com evidência de assistido não pode ser inserido/reinserido na watchlist**
  (`WatchlistEntryServiceImpl.insertEntry`, `ContentWatchEligibilityServiceImpl`): MOVIE é inelegível
  quando existe qualquer `DiaryEntry` direta, mesmo com `ignore = true`; SERIES é inelegível quando
  existe qualquer `DiaryEntry` direta de série, temporada ou episódio daquela série, sem exigir
  conclusão completa. Uma `ImportedWatchAssertion` com cobertura `UNKNOWN` também bloqueia a série ou
  filme correspondente. As consultas usam `EXISTS`, sem contar todo o histórico.
- **Mutação de diário e inclusão na watchlist compartilham lock por dono**
  (`UserContentMutationLock`, `DiaryEntryServiceImpl`, `WatchlistEntryServiceImpl`): criação, bulk,
  edição e exclusão de evidência de diário e a inclusão na watchlist adquirem `content-state:<userId>`.
  Inclusões na watchlist resolvem referências TMDB e atualizam o snapshot compartilhado de lançamento
  antes dos locks; a elegibilidade é reavaliada sob `content-state`, depois é adquirido o lock da watchlist
  (`watchlist|<userId>`). A criação de diário segue a mesma ordem ao remover o conteúdo da watchlist.
  O lock é por usuário, portanto mudanças de pessoas diferentes não se serializam. Referências usadas pelo
  cascade automático de série/temporada são preparadas antes do lock. As conclusões automáticas são gravadas
  na mesma transação do evento de diário, então uma falha reverte ambos e também a remoção da watchlist.
  `updateDiaryEntry` verifica novamente a existência e atualiza a entidade após adquirir o lock, para uma
  edição que esperou por uma exclusão não recriar uma linha obsoleta nem sobrescrever outros campos editados
  em paralelo.
- **A posição é única globalmente por usuário, sem separar `type`** (constraint
  `uq_watchlist_entries_user_id_position`, migration `V66__make-watchlist-position-global.sql`). A
  migration reindexa as linhas existentes por `created_at ASC, id ASC`; inserção, remoção e movimento
  usam `AdvisoryLock` com a chave `watchlist|<userId>` para preservar posições sem lacunas em chamadas
  concorrentes. Remoções automáticas de Diary e Dropped passam pelo mesmo fechamento global.
- **Datas de lançamento são snapshots compartilhados, não campos de `Content`**
  (`ContentReleaseDateSnapshotServiceImpl` e `content_release_date_snapshots`) — filme usa a data
  selecionada em `release_dates` pela `preferredRegion` do dono, série usa `first_air_date`, e data
  ausente ou inválida permanece nula. O GET resolve os filmes somente da página, mas resolve todas
  as séries do conjunto filtrado para que `upcomingCount` seja global e exato: snapshot ausente é
  preenchido de forma síncrona e falha transitória vira `502`; snapshot vencido mantém a data anterior
  e agenda refresh assíncrono com uma tarefa por chave. A tarefa reivindica o snapshot com lease
  condicional no banco, evitando refresh duplicado entre instâncias; falhas também entram em backoff
  de 60 minutos sem sobrescrever uma atualização concorrente bem-sucedida. A resolução síncrona de
  snapshots ausentes usa no máximo quatro chamadas simultâneas ao TMDB e submete as resoluções em lotes
  desse mesmo tamanho, evitando crescimento ilimitado da fila do executor. `upcomingCount` conta somente
  séries com snapshot `FOUND` e data posterior ao dia atual, respeitando o filtro opcional.
- **POST reutiliza snapshot fresco** (`ContentReleaseDateSnapshotServiceImpl.writeThrough`); só busca
  o TMDB quando a chave ainda não existe ou o snapshot venceu. O job periódico tenta novamente snapshots
  vencidos e, em falha, preserva a data/status anteriores e agenda uma nova tentativa.
- **`removeEntryIfPresent` é a variante best-effort de `removeEntry`** (`WatchlistEntryServiceImpl`,
  ambos compartilham `deleteAndCloseGap`) — não lança `NotFoundException` quando não há entrada pra
  remover, e é resolvida por `userId`+`type`+`contentId` (não por id da entrada), já que quem chama
  não sabe se existe nada pra remover. Único consumidor hoje: `DiaryEntryServiceImpl`, ao logar um
  conteúdo (ver regra em DiaryEntry sobre remoção automática da watchlist/dropped).
- **`insertEntry` (`POST /users/me/watchlist/{type}`) é limitado por `RequestThrottler`** (chave
  `watchlist-action|<userId>`, `app.rate-limit.watchlist-action`, 20 requisições/5 min por padrão em
  dev) — mesma correção e mesmo motivo do item equivalente em Top5Entry (item 5 de
  `docs/pending/audit-completa-2026-09-04.md`): chama `ContentService.getOrCreateReference` sem
  throttle nenhum antes dessa correção. `getWatchlist`/`moveEntry`/`removeEntry` continuam sem
  throttle — não chamam `getOrCreateReference`.

- **A Watchlist visual é uma leitura separada e aditiva** (`WatchlistEntryServiceImpl.getWatchlistView`):
  `GET /users/{userId}/watchlist/view` aplica type e gênero antes de status, ordenação e paginação;
  `ALL`/`NEW`/`IN_PROGRESS`/`UPCOMING` são estados derivados e `aggregate` cobre o conjunto filtrado
  completo. A resposta usa `WatchlistCardDTO`/`ContentCardDTO` e não altera o contrato paginado legado.
  `card.viewerState` é resolvido para o viewer autenticado, enquanto o poster customizado usa o dono da
  watchlist; o `status` da linha permanece distinto de `viewerState.watchStatus`.
- **Ordenações materializadas têm limite explícito** (`maxMaterializedSortCandidates`): `TITLE` e
  `RATING` rejeitam o conjunto filtrado acima do limite antes de resolver snapshots, progresso ou
  cards; as ordenações locais não usam esse limite. O card completo é montado somente para a página,
  enquanto a materialização exige apenas a faceta necessária.
- **`RATING` prioriza a média pública da Watchwise e desempata pela nota do TMDB**
  (`WatchlistEntryServiceImpl.materializedSortCards`, `sortCandidates`, `compareRatings`): compara
  `ContentCard.stats.averageScore` primeiro e `ContentCard.tmdbVoteAverage` depois, aplicando a mesma
  direção aos dois critérios. Cada valor nulo fica por último; quando a média comunitária é nula para
  ambos, o TMDB ordena dentro desse grupo. Empates completos preservam o UUID crescente da entrada.
- **A leitura visual não cria conteúdo nem cacheia o envelope** (`WatchlistEntryServiceImpl`): ela usa
  coordenadas e referências locais para montar cards, resolve snapshots compartilhados de lançamento
  e progresso em lote, mas não chama `ContentService`/`/contents/details` e não coloca estado pessoal
  em cache compartilhado. O refresh permitido é o read-through já existente dos snapshots de data.
- **Metadados de episódios, nota TMDB e média comunitária enriquecem as duas leituras sem persistência
  em `Content`** (`WatchlistEntryServiceImpl.getWatchlist`, `ContentCardAssembler`,
  `ContentStatsServiceImpl`): `GET /users/{userId}/watchlist` retorna `numberOfEpisodes` como total
  TMDB para SERIES e null para filmes ou metadata indisponível, `tmdbVoteAverage` do TMDB (null quando
  indisponível) e `communityAverageScore` como agregado público existente (null sem notas públicas).
  `GET /users/{userId}/watchlist/view` expõe os mesmos valores nos campos de card
  `numberOfEpisodes`, `tmdbVoteAverage` e `stats.averageScore`. A metadata TMDB segue a resolução/cache
  compartilhados já usados pelos cards; filtros, ordenação, paginação e demais regras de leitura
  permanecem os mesmos.

## DroppedEntry

- **O `comment` do drop é a review textual opcional; não existe `score` em `DroppedEntry`** (`DroppedEntryServiceImpl.markAsDropped`). Quando presente, esse texto também participa de `GET /contents/{contentId}/reviews`, identificado por `source = DROPPED`; a consulta mistura reviews de diário e de dropped por `createdAt`.
- **`DroppedEntry` é um alvo social próprio** (`CommentServiceImpl`/`LikeServiceImpl`) — comentários e curtidas apontam para a linha do dropped, não para o `Content` nem para uma `DiaryEntry` relacionada. O alvo segue a visibilidade do perfil do dono: próprio dono, perfil público ou seguidor aceito; replies precisam apontar para outro comentário do mesmo dropped.
- **Curtidas de dropped são idempotentes e mantêm `likesCount` desnormalizado** (`LikeServiceImpl.likeDroppedEntry`/`unlikeDroppedEntry`) — o insert e o incremento rodam juntos em `NewTransactionExecutor`, concorrência que perde a constraint é resolvida como sucesso idempotente, e o decremento só ocorre quando o `DELETE` removeu uma linha.
- **Apagar/desmarcar um dropped remove seus comentários e curtidas por cascade do banco** (`V60__add-dropped-social-targets.sql`); registrar o conteúdo no diário continua removendo a linha `DroppedEntry` e, portanto, suas interações sociais.
- **`type` só aceita `MOVIE` ou `SERIES`** — mesmas duas camadas de defesa do Top5Entry/WatchlistEntry:
  `@PathVariable MovieOrSeriesType` nos endpoints (erro de binding já correto, sem `SEASON`/`EPISODE`
  na lista de valores aceitos) mais `DroppedEntryServiceImpl.validateType` como segunda camada pra
  chamadas diretas ao service.
- **Marcar como abandonado é idempotente e faz upsert do `comment`, não um create-only**
  (`DroppedEntryServiceImpl.markAsDropped`) — marcar um conteúdo já marcado não é erro; se já existe uma
  marcação para esse `userId`+`type`+`contentId`, um `comment` informado (não-nulo) sobrescreve o valor
  salvo, e um `comment` omitido/nulo deixa a marcação existente intacta (`applyCommentIfProvided`). Só
  quando não existe nenhuma marcação é que uma linha nova é criada, com o `comment` do request (podendo
  ser nulo).
- **Marcar como abandonado remove automaticamente a entrada correspondente da watchlist, se existir**
  (`DroppedEntryServiceImpl.markAsDropped`, via `WatchlistEntryService.removeEntryIfPresent`) — chamado
  toda vez que `markAsDropped` roda, tanto na criação de uma marcação nova quanto na remarcação
  idempotente de uma já existente (não só na primeira vez), já que a intenção do usuário é sempre "não
  quero mais isso na fila de quero assistir". Espelha o mesmo efeito colateral que `POST /diary` já tem
  sobre a watchlist (ver regra em DiaryEntry) — `unmarkAsDropped` não tem o efeito inverso, desmarcar
  como abandonado não reinsere de volta na watchlist.
- **A remoção da watchlist e a marcação como abandonado são atômicas entre si** —
  `markAsDropped` é `@Transactional`, então o `removeEntryIfPresent` (também `@Transactional`, sem
  propagação própria) roda dentro dessa mesma transação ambiente em vez de comitar isoladamente. Antes
  dessa correção (2026-08-24), as duas operações comitavam de forma independente; se a criação/upsert do
  `DroppedEntry` falhasse por qualquer motivo além da corrida de constraint já tratada (erro transitório
  de BD, etc.), o item saía da watchlist sem nunca virar "dropped" — sem estar em nenhum dos dois
  lugares, sem rollback possível. Ver ressalva abaixo sobre o `REQUIRES_NEW` da criação em si.
- **Criação idempotente e resistente a corrida, mesmo padrão de `FollowedPersonServiceImpl.followPerson`/
  `ContentServiceImpl.getOrCreateReference`** (`DroppedEntryServiceImpl.markAsDropped`) — a checagem de
  existência e o `saveAndFlush` de uma marcação nova rodam numa transação própria
  (`NewTransactionExecutor.runInNewTransaction`), pra uma falha de constraint não contaminar a
  transação do chamador; se dois requests concorrentes tentam marcar o mesmo `userId`+`type`+`contentId`
  ainda inexistente, quem perde a corrida busca de novo e aplica o `comment` (se informado) na linha que
  o outro request já criou, em vez de propagar erro — só relança a exceção original se a busca de
  recuperação também não achar nada. Essa transação continua sendo fisicamente separada da transação
  ambiente de `markAsDropped` (por design — ver CLAUDE.md sobre `NewTransactionExecutor`), então ela
  comita de forma independente assim que tem sucesso; a janela de não-atomicidade que resta é só entre
  esse commit bem-sucedido e o commit final da transação ambiente (que só cobre a remoção da watchlist,
  já sem mais nenhuma operação depois dela) — não a falha ampla que existia antes.
- **Desmarcar é idempotente e nunca cria um `Content` novo** (`DroppedEntryServiceImpl.unmarkAsDropped`)
  — diferente de `markAsDropped` (que chama `ContentService.getOrCreateReference`), desmarcar só busca
  um `Content` já existente por `tmdbId`+`type` (`ContentRepository.findByTmdbIdAndType`); se essa linha
  não existe, ou existe mas não há marcação pra esse usuário, a chamada não faz nada — nunca é erro.
- **Mesmo conteúdo não pode ter duas marcações pro mesmo usuário+tipo** (constraint
  `uq_dropped_entries_user_id_type_content_id`, mapeada pela recuperação de corrida acima — nunca vira
  `409` de fato pro cliente, já que o caminho normal sempre acha a linha existente antes de tentar
  inserir).

## DiaryEntry

- **Limite de itens por página** (`DiaryEntryController.clampPageSize`) — Diário, visão do
  Diário e resenhas do usuário ajustam tamanhos pedidos ao intervalo de 1 a 100. A leitura
  agrupada por cursor mantém o limite de 30.

- **Cinema e resumo na listagem** (`DiaryEntryController`, `DiaryEntryReadRepositoryImpl`) —
  `theaterOnly=true` filtra antes da paginação. `includeSummary=true` acrescenta o resumo do
  diário somente na primeira página. O resumo usa as mesmas regras de acesso da leitura dedicada.

- **Remoção de histórico por temporada e por IDs** (`DiaryEntryServiceImpl.deleteDiaryEntriesForSeason`,
  `deleteDiaryEntries`) — ambas operam no diário do usuário autenticado sob o lock de estado de conteúdo.
  A temporada inclui todas as passadas e as evidências importadas daquela temporada. O lote de IDs
  devolve 404 antes de apagar qualquer evento se um ID não estiver no diário do usuário. Os vínculos
  de importação dos registros removidos viram `TOMBSTONE` e as séries afetadas são sinalizadas para
  recalcular o progresso. Notas e resenhas independentes de série e temporada são preservadas.

- **Diary history exposes the series owner's poster override on episode entries** (`DiaryEntryServiceImpl.enrichDiaryPage`, `getDiaryEntry`, `seriesCustomPosterUrlFor`): `seriesCustomPosterUrl` is resolved from the parent-series card already loaded for the diary owner, separately from `customPosterUrl` for the watched episode; it remains null when no valid override is available.
- **Novas escritas são eventos MOVIE/EPISODE; conclusões não criam DiaryEntry** (`DiaryWatchCommandServiceImpl.recordPrepared`, `DiaryEntryServiceImpl.createDiaryEntry`): o writer interno recebe `MediaReference` já preparado, valida MOVIE/EPISODE e persiste a passada sob `UserContentMutationLock`, incluindo companions, limpeza de watchlist/dropped e invalidação da revisão da série na mesma transação. `watchedAt` é metadado interno confiável de origem, preservado com precisão de instante e exposto apenas na resposta; `DiaryEntryCreationDTO` não o aceita. O writer não depende de `platformimport` e nunca cria conclusão automática.
- **Bulk é um comando idempotente que expande para eventos de episódio reais** (`DiaryEntryServiceImpl.createDiaryEntriesInBulk`, `bulkLogSeason`, `bulkLogSeries`; `UserActionExecutorImpl`): `POST /diary/bulk` exige `Idempotency-Key`, usa hash canônico do payload e persiste a resposta completa no mesmo recibo transacional. Mesma chave/payload reproduz a resposta; mesma chave com payload diferente retorna `409`; chave nova pode iniciar rewatch. O planner escolhe a menor passada incompleta usando coordenadas reais de episódio. A resposta inclui apenas eventos EPISODE inseridos e descritores derivados ancorados num evento real. Quando o comando pedido é SERIES/SEASON, os eventos EPISODE de nível inferior são persistidos com `ignore=true` para não gerar um post por episódio no feed; isso não apaga os eventos nem sua evidência de conclusão. A conclusão do nível pedido é derivada em `/diary/view`, não uma DiaryEntry/feed item.
- **Agenda preparada em cache para descritores de avaliação** (`CalendarCompletionScopeLoader`):
  o registro em lote aproveita o escopo preparado em cache quando o PostgreSQL confirma
  cobertura completa, vigente, já lançada e com as mesmas coordenadas. No lote de série,
  a confirmação das temporadas regulares elegíveis usa leituras em conjunto. Sem comprovação,
  o cache sozinho não habilita o descritor.
- **Finale persistido não pode truncar episódios lançados no bulk** (`DiaryEntryServiceImpl.resolveSeasonFinaleEpisodeNumber`): quando há datas de episódio no TMDB, a resolução combina o finale persistido elegível com o maior episódio lançado até o cutoff, usando o maior número. `bulkEpisodeNumbers` continua filtrando cada episódio por `airDate <= cutoff`, portanto datas históricas e episódios ainda não lançados preservam o limite da requisição. Sem datas parseáveis, o fallback existente para o finale persistido ou explícito continua valendo.
- **Wipe explícito de série apaga todos os eventos de episódio e opiniões inline, preservando opiniões independentes** (`DiaryEntryServiceImpl.deleteAllDiaryEntriesForSeries`, `ImportedWatchAssertionRepository`, `ImportLedger.markDeletedByTarget`): o escopo inclui DiaryEntry EPISODE de qualquer passada e as assertions importadas da série; score/comment embutidos nos eventos também são apagados. Links de origem viram `TOMBSTONE` antes do commit. ContentRating e ContentReview independentes de SERIES/SEASON permanecem.
- **Filtros/opções de séries no diário são derivados dos eventos de episódio**: `seriesTmdbId` é o ID normalizado da série em `DiaryEntry` EPISODE; não existe DiaryEntry SERIES/SEASON para filtrar nem contar.
  The `score` filter is exact and accepts only values from 1 through 10.
- **Diary series options count episode events and rewatches**
  (`DiaryEntryRepository.findSeriesEntryCountsByUserId`): episodes are grouped by `seriesTmdbId`; each persisted episode event counts, including repeated watches.
- **Series option titles use the target user's preferred language**
  (`DiaryEntryServiceImpl.getDiarySeriesOptions`): a TMDB `NotFound` keeps the option with a null
  title, while TMDB unavailability is returned as `502`.
- **Perfil não depende de DiaryEntry SERIES/SEASON** (`ProfileSummaryDataReaderImpl`): `recentActivity` lê conclusões de série apenas de projeções atuais (revisão/agenda/validade compatíveis); reviews recentes de série combinam DiaryEntry EPISODE com ContentReview WRITTEN_REVIEW de SERIES/SEASON. `ProfileDiaryPreviewSource` distingue qual tipo de ID cada prévia contém. Reviews importadas com apenas `sourcePublishedOn` ordenam a partir da meia-noite UTC e preservam essa data no preview, independente do fuso padrão da JVM; timestamps e eventos de DiaryEntry mantêm a apresentação local existente.
- **Summary também carrega o Top 5 da categoria selecionada** (`ProfileSummaryDataReaderImpl`, `Top5EntryReaderImpl`, `ProfileSummaryReaderImpl`): `top5` preserva posição, nota e campos da leitura dedicada, acrescenta `hasWatched` e card visual, e permanece `[]` quando não há entradas. A lista e as notas usam o leitor interno compartilhado com o GET dedicado, que mantém sua validação de acesso antes da leitura.
- **`hasWatched` de Top 5 SERIES exige conclusão completa e vigente da série**: a consulta de contagens já usada por `recentActivity` recebe a união deduplicada dos IDs de atividade e Top 5. Para MOVIE, qualquer evento válido do dono conta; para SERIES, só projeções atuais com passagem completa e compatível com revisão, calendário, marcador e validade contam. Temporada concluída, episódios assistidos, nota ou abandono sem conclusão da série não contam. Se só o Top 5 tem itens, a contagem é consultada uma vez; se não há IDs em nenhuma lista, ela é omitida.
- **Cards de Top 5 compartilham a montagem visual do Summary**: seus conteúdos entram no mesmo `ContentCardAssembler` e usam idioma/região preferidos e pôster personalizado do dono, com a mesma resposta parcial quando os metadados externos faltam. O cliente carrega detalhe sob demanda quando a pessoa escolhe editar ou compartilhar; não precisa da chamada dedicada de Top 5 ao abrir o Profile.
- **Diary History score ranges are inclusive and mutually exclusive with the exact score filter**
  (`DiaryEntryServiceImpl.validateScoreRange`): `scoreFrom` and `scoreTo` accept values from 1 through
  10, `scoreFrom <= scoreTo`, and sending `score` together with either bound returns `400`.
- **Diary History server ordering is stable and applied before pagination**
  (`DiaryEntryReadRepositoryImpl`): `NEWEST`/`OLDEST` use `createdAt` and `id`, while rating orders put
  null scores last and use `createdAt`/`id` as deterministic tie-breakers. Title ordering is not exposed
  because Content does not persist TMDB titles.
- **Diary and Content Review responses calculate comment counts in batches**
  (`CommentPreviewAssembler.countDiaryEntries`/`countDroppedEntries`): the count query is separate from
  recent-comment preview loading, missing targets serialize as zero, and no per-card comment query is run.
- **Daily History summaries use a deterministic date bucket**
  (`DiaryEntryReadRepositoryImpl.findDailySummary`): `watchedDate` is preferred and `createdAt`'s
  calendar date is the fallback when watchedDate is null. Plays count diary rows, including rewatches,
  and runtime sums null content runtimes as zero.
- **Home exposes the normalized distinct-series count**
  (`DiaryEntryRepository.findHomeWatchAggregate`/`SummaryServiceImpl.getHomeSummary`): SERIES rows use
  their tmdbId, SEASON/EPISODE rows use seriesTmdbId, MOVIE rows do not contribute, and rewatches do not
  increase the count.
- **Direct Diary reads reuse the list visibility rule**
  (`DiaryEntryServiceImpl.getDiaryEntry`): only the owner, a public profile, or an accepted follower can
  read the enriched entry.
- **`GET /users/{userId}/diary/view` combines persisted and derived timeline rows before pagination**
  (`DiaryViewRepositoryImpl`/`DiaryViewServiceImpl`): MOVIE/EPISODE diary rows are combined with valid
  SEASON/SERIES completion projections in one count/order/paging query. Derived rows share their
  anchor's group sort key and precede that anchor in the descending response; rows tied to the same
  anchor sort by `SERIES`, then `SEASON`, then `EPISODE`. Both grouped and ungrouped reads use this order
  before pagination. Derived rows never expose an invented `diaryEntryId` and are filtered by the current
  history and calendar revisions. After page keys are selected,
  `DiaryViewServiceImpl` batch-loads the owner's
  current `ContentRating` rows and `ContentReview` rows for the page's content IDs, then fills
  `currentScore`, `currentRatingVersion`, review previews and review counts without per-item reads.
  Current ratings are content-wide; derived review previews/counts are narrowed to the same content and
  `watchNumber` as the derived row. Only non-blank review text counts. B4 owns opinion writes and
  eligibility; B3 owns this read-side projection and keeps review filters in the combined SQL source.
- **Completion projections are invalidated locally on diary mutations**
  (`DiaryProjectionInvalidator`): create, update, delete, delete-series and bulk diary paths increment
  only the affected user's `(user, seriesTmdbId)` history revision under `UserContentMutationLock`.
  Refresh uses revision zero when the state does not yet exist, so a concurrent first write creating
  revision one cannot be mistaken for the pre-write snapshot; retries reload episode watches.

- **Registrar um evento remove watchlist/dropped do conteúdo correspondente** (`DiaryWatchCommandServiceImpl.removeFromWatchlistAndDropped`): MOVIE remove o filme; EPISODE resolve a série-pai existente e remove a série. Cada EPISODE expandido de bulk usa o mesmo writer; a operação é idempotente e transacional com o evento, e não é revertida ao apagar o diário depois.
- **`watchedInTheater` só pode ser definido (não-nulo) se o `Content` for do tipo `MOVIE`**
  (`DiaryWatchCommandServiceImpl.validateCommand` e `DiaryEntryServiceImpl.assertWatchedInTheaterAllowed`) — `400` caso contrário, validado tanto na
  criação (contra o tipo do `Content` resolvido) quanto na atualização (contra o tipo do `Content` já
  associado à entrada, já que `content` não é mais editável).
- **`watchNumber` é calculado pelo writer sob lock, nunca aceito do request** (`DiaryWatchCommandServiceImpl.recordPrepared`)
  — `MAX(watchNumber existente pro usuário+conteúdo) + 1`, exceto o primeiro log de MOVIE com
  `isRewatch=true`, que usa 2; EPISODE ignora `isRewatch`. O planner de bulk passa o número da menor
  passada incompleta, também decidido sob o lock. Imutável depois de criado.
- **`isRewatch` só altera o primeiro log MOVIE** (`DiaryEntryServiceImpl.createDiaryEntry`): `true`
  posiciona a primeira passada em `watchNumber=2`; para EPISODE o campo é ignorado. Em logs seguintes
  o writer sempre usa `MAX(watchNumber)+1`. `isRewatch` não é persistido nem existe em
  `DiaryEntryUpdateDTO`.
- **`ignore` só controla a visibilidade do evento no feed** (`DiaryEntryRepository.findFeedCandidates`, filtro `d.ignore = false`) — escritas diretas MOVIE/EPISODE e eventos no nível solicitado são criados com `ignore=false`; EPISODEs expandidos abaixo do nível solicitado por bulk SERIES/SEASON recebem `ignore=true`. A flag não remove evidência do diário nem altera projeções; não há mais `autoGenerated` nem reset associado a `PATCH`.
- **`runtimeMinutes` no `POST /diary/bulk` é sempre resolvido pelo backend via TMDB, pros dois tipos
  (`SEASON` e `SERIES`) — nunca mais client-supplied em nenhum dos dois, desde 2026-09-03**
  (`DiaryEntryServiceImpl.bulkLogSeason`/`bulkLogSeries`/`bulkLogEpisode`/
  `episodeRuntimeMinutesFromTmdb`). Passou por quatro versões ao longo de 2026-09-01/02/03: 1ª aceitava
  `episodeRuntimeMinutes` (`SEASON`) / mapa temporada→episódio (`SERIES`) vindos do cliente pros dois
  tipos; 2ª trocou os dois por resolução automática via TMDB; 3ª reverteu só a metade `SEASON` de volta
  pra client-supplied (o cliente numa tela de temporada específica já tem o `runtime` de cada episódio
  em mãos); 4ª (final, 2026-09-03) reverteu a reversão de novo — `SEASON` também passou a derivar do
  TMDB, porque a temporada é a mesma `TmdbSeasonFullDetails` que `bulkLogSeason` **já busca**
  incondicionalmente por outro motivo (`finaleEpisodeNumber`, validação de `watchedDate`), então
  reaproveitar essa mesma resposta pra `runtimeMinutes` não paga nenhuma chamada TMDB extra — o
  argumento de custo que motivou a 3ª versão não se sustentava. Isso fechou, pro tipo `EPISODE`, o
  mesmo gap de "cliente pode gravar `runtimeMinutes` incorreto num `Content` compartilhado" que já
  tinha sido fechado pra `MOVIE`/`SERIES` (ver `genres`/`releaseYear`/`countries`/`runtimeMinutes` na
  seção `Content`).
  - **`SEASON`**: `bulkLogSeason` chama `episodeRuntimeMinutesFromTmdb(seasonDetails)` sobre a mesma
    `TmdbSeasonFullDetails` já buscada, e passa `trustedRuntimeMinutes = true` pra
    `bulkLogEpisode`/`getOrCreateReference` — mesmo tratamento que `SERIES` já tinha. O campo
    `DiaryEntryBulkCreationDTO.episodeRuntimeMinutes` foi removido do contrato (cliente não envia mais
    nada de runtime nesse request).
  - **`SERIES`**: inalterado — busca, uma vez por temporada envolvida no bulk (não por episódio — a
    resposta de `/tv/{seriesId}/season/{seasonNumber}` já traz o `runtime` de todos os episódios
    daquela temporada de uma vez, `TmdbEpisodeSummary.runtime`), e alimenta
    `ContentRefCreation.runtimeMinutes` de cada `EPISODE` criado. Decisão consciente de **não** usar
    uma média (total da série ÷ número de episódios) escrita direto no `Content` — teria dois
    problemas: o valor aproximado ficaria permanente e compartilhado entre todos os usuários, e não
    haveria como reverter/corrigir sem uma segunda estrutura de dados. Episódio sem `runtime` na
    resposta do TMDB simplesmente não recebe `runtimeMinutes`. Se o TMDB estiver indisponível ao
    buscar uma dessas temporadas, o bulk inteiro falha com `502` em vez de logar sem `runtimeMinutes`.
- **Fora do bulk, `EPISODE.runtimeMinutes` também deixou de ser client-supplied — o backend faz uma
  chamada nova `getEpisodeFullDetails` quando cria um `EPISODE` novo e não recebeu um valor confiável
  de um chamador interno** (`ContentServiceImpl.resolveNewContentMetadata`/`backfillMissingTmdbMetadata`,
  overload `getOrCreateReference(dto, trustedRuntimeMinutes)` — `trustedRuntimeMinutes = true` vem de
  `bulkLogSeason`/`bulkLogSeries` e, desde 2026-09-04, também do `POST /diary` de uma entrada
  individual de `EPISODE` (`DiaryEntryServiceImpl.withDerivedEpisodeFinaleFlags`, que já busca a
  temporada pra derivar `isSeasonFinale`/`isSeriesFinale` e extrai o `runtime` do episódio sendo
  logado dessa mesma resposta — nenhuma chamada TMDB extra); `POST /contents/reference` direto, e o
  próprio `POST /diary` individual quando a temporada retornada pelo TMDB ainda não tem o `runtime`
  daquele episódio específico, usam `trustedRuntimeMinutes = false` e pagam essa chamada nova —
  cacheada, então só custa de verdade na primeira vez que aquele episódio específico é referenciado
  por qualquer usuário). Como efeito colateral, essa chamada também verifica que aquele número de
  episódio existe de verdade na temporada — fecha, só pra esse caminho, o gap que `assertExistsOnTmdb`
  (ver abaixo) deixava aberto (verificava só a série-mãe, nunca o número da temporada/episódio em si).
- **`POST /diary` de uma entrada individual não faz mais duas chamadas TMDB pro mesmo `tmdbId`/
  `seriesTmdbId` quando o conteúdo ainda não existe como `Content`** (auditoria
  `docs/pending/tmdb-request-audit-2026-09-04.md`, corrigido em 2026-09-04). Antes, `resolveReleaseDate`
  (validação de `watchedDate` contra a data de lançamento) consultava o TMDB no idioma preferido do
  usuário, e `getOrCreateReference` consultava de novo em `en-US` — como o cache do `TmdbClient` é
  chaveado por `(id, idioma)`, as duas só reaproveitavam uma da outra se o usuário usasse `en-US`.
  `DiaryEntryServiceImpl.resolveReleaseDate` (usado tanto na criação quanto em `updateDiaryEntry`)
  passou a sempre consultar `TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE` (a mesma constante
  `en-US` que `getOrCreateReference` já usava — ver `assertExistsOnTmdb` abaixo), já que `releaseDate`
  não varia por idioma no TMDB — a segunda chamada agora bate na mesma entrada de cache da primeira.
  Fecha a duplicidade pra `MOVIE`; pra `EPISODE`, a mesma auditoria motivou o item logo acima
  (`trustedRuntimeMinutes = true` reaproveitando a busca de temporada), já que ali a duplicidade era
  de endpoint (`getSeasonFullDetails` vs. `getEpisodeFullDetails`), não de idioma.
- **`genres`/`releaseYear`/`countries`/`runtimeMinutes` (`MOVIE`) do `content` de nível superior de
  `POST /diary/bulk` são sempre rejeitados com `400` — nunca aceitos, nem pra `SEASON` nem pra
  `SERIES`** (`ContentServiceImpl.validate`, aplicado uniformemente já que `MOVIE`/`SERIES` também
  passaram a rejeitar esses campos — ver seção `Content`). Antes de 2026-09-03, `SERIES` os aceitava
  silenciosamente sem validar (nem rejeitava, nem usava); agora o comportamento é o mesmo pros dois
  tipos: `400` explícito.
- **Pra `type = SERIES`, `genres`/`releaseYear`/`countries` continuam derivados sozinhos do TMDB pelo
  backend** — só que desde 2026-09-03 essa derivação não é mais um método específico de
  `DiaryEntryServiceImpl` (`backfillSeriesMetadataIfNeeded`, removido), e sim o comportamento padrão de
  `ContentServiceImpl.getOrCreateReference` pra **qualquer** criação/referência de `Content` tipo
  `SERIES`, não só a que passa pelo bulk (ver seção `Content` — mesma lógica agora vale pra
  `Top5Entry`/`Watchlist`/`UserListItem`/`POST /contents/reference` direto). `bulkLogSeries` continua
  chamando `getOrCreateReference` com uma referência nua (`ContentRefCreationDTO` sem nenhum dos três
  campos) logo no início, antes do loop de episódios, só que agora puramente pelo efeito colateral de
  garantir que o `Content` `SERIES` existe e tem a metadata preenchida — a derivação em si já é
  responsabilidade do `ContentServiceImpl` chamado, best-effort quando a referência já existe (ver
  `backfillMissingTmdbMetadata` na seção `Content`), hard-fail (`404`/`502`) só na primeira vez que
  aquele `tmdbId` de série é referenciado por qualquer usuário, mesma regra de qualquer `MOVIE`/`SERIES`
  novo.
- **`ContentService.getOrCreateReference` verifica a existência do `tmdbId`/`seriesTmdbId` no TMDB
  antes de criar uma referência nova — só na primeira vez que essa referência é criada, nunca pra
  uma já existente** (`ContentServiceImpl.resolveNewContentMetadata`/`requireFound`, decidido
  2026-09-03, depois de uma auditoria mostrar que nenhum caminho de escrita do app verificava se o
  `tmdbId` informado pelo cliente correspondia a algo real — qualquer string virava uma linha de
  `Content` permanente e compartilhada). Chamado logo depois de `findExisting(normalized)` devolver
  vazio, antes do bloco de criação:
  - `MOVIE` → `TmdbClient.getMovieFullDetails(tmdbId, "en-US")`; `SERIES` →
    `TmdbClient.getTvFullDetails(tmdbId, "en-US")` (a mesma resposta também alimenta
    `genres`/`releaseYear`/`countries`/`runtimeMinutes`, ver seção `Content`); `SEASON`/`EPISODE` →
    também `getTvFullDetails`, mas com `seriesTmdbId` — só confirma que a série existe, **não**
    verifica se aquele `seasonNumber` é real (`EPISODE` fecha isso pro número do episódio, via a
    chamada `getEpisodeFullDetails` do item acima, quando `trustedRuntimeMinutes = false`; `SEASON`
    continua sem checagem própria do `seasonNumber`).
  - Idioma fixo `en-US` pra essa checagem (constante pública `TmdbClient.LANGUAGE_INDEPENDENT_LOOKUP_LANGUAGE`,
    antes uma constante privada de `ContentServiceImpl` chamada `EXISTENCE_CHECK_LANGUAGE` — promovida
    a compartilhada em 2026-09-04 pra que `DiaryEntryServiceImpl.resolveReleaseDate` também pudesse usar
    a mesma chave de cache, ver logo abaixo), independente do `preferredLanguage` de quem chama —
    `getOrCreateReference` não tem acesso a esse contexto (é chamado por
    `Top5EntryServiceImpl`/`WatchlistEntryServiceImpl`/`DroppedEntryServiceImpl`/
    `UserListItemServiceImpl`/`DiaryEntryServiceImpl`/`ContentTrackingServiceImpl`/
    `FollowedPersonTrackingServiceImpl` sem nenhum deles passar idioma) e, como só o *status* da
    resposta importa aqui (existe ou não), o idioma da checagem é irrelevante pro resultado —
    fica numa entrada de cache própria, sem "esquentar" o cache do idioma real do usuário.
  - `TmdbLookupResult.NotFound` → `NotFoundException` (`404`, "No movie/series/episode found on TMDB
    for the given id" — pra `SEASON`/o caminho série-mãe de `EPISODE` a mensagem sempre fala
    "series", já que é o `seriesTmdbId` que foi verificado). `TmdbLookupResult.Unavailable` →
    `TmdbUnavailableException` (`502`), igual a qualquer outra chamada TMDB do app.
  - `TmdbClient` foi refatorado pra isso: os quatro métodos `get*FullDetails` passaram de
    `Optional<T>` pra `TmdbLookupResult<T>` (`Found`/`NotFound`/`Unavailable`, `sealed interface`),
    já que um 404 confirmado do TMDB e uma indisponibilidade real (timeout, 5xx, rede) antes eram
    indistinguíveis (os dois viravam `Optional.empty()`). `callWithRetry` agora nunca reten­ta um
    404 (não tem por quê — o TMDB não vai mudar de ideia na mesma requisição), só retenta falhas
    genuinamente transitórias. Todo caller pré-existente (`ContentDetailsServiceImpl`,
    `DiaryEntryServiceImpl`) ganhou um `.toOptional()` mecânico pra manter o comportamento antigo
    inalterado (`NotFound`/`Unavailable` ainda colapsam pra `Optional.empty()` → `502` nesses
    pontos, sem distinção — só `ContentServiceImpl.requireFound` usa a distinção de verdade). O cache
    (`@Cacheable`, `unless = "#result.isUnavailable()"` nessa época — trocado por Caffeine chamado
    direto em `TmdbClient.cachedLookup` em 2026-09-04, ver seção `Content`, mesma regra preservada
    com outro mecanismo) agora nunca guarda uma falha transitória — diferente de antes, quando
    `Optional.empty()` por indisponibilidade ficava cacheado pela TTL inteira de 24h por acidente
    (Spring desembrulha `Optional` antes de avaliar `unless`, então `#result == null` funcionava
    certo antes só por coincidência; `TmdbLookupResult` não é desembrulhado, então
    `#result.isUnavailable()` funcionava do jeito certo, de propósito, enquanto o mecanismo ainda
    era `@Cacheable`).
  - Efeito colateral em `POST /diary/bulk`: como `bulkLogEpisode` cria cada `EPISODE` via
    `getOrCreateReference`, todo episódio novo de um bulk de `SEASON`/`SERIES` passa a chamar
    `getTvFullDetails` pela primeira vez nesse caminho (antes, bulk de `SEASON` só usava
    `getSeasonFullDetails` — nunca precisava de `getTvFullDetails`). Como é a mesma chave de cache
    (`seriesTmdbId`+idioma) pra todos os episódios da mesma série numa mesma chamada, só o primeiro
    episódio paga uma requisição real ao TMDB — os demais reaproveitam o cache. Como
    `trustedRuntimeMinutes = true` em ambos os bulks, `getEpisodeFullDetails` nunca é chamado ali —
    a verificação por-episódio (ver item acima) só se aplica fora do bulk.
- **`finaleEpisodeNumber`/`finaleSeasonNumber`/`seasonFinaleEpisodeNumbers`, em `POST /diary/bulk`,
  deixaram de ser obrigatórios quando não há finale conhecido no banco — o backend deriva do TMDB
  como fallback, mantendo o valor explícito como override opcional**
  (`DiaryEntryServiceImpl.resolveSeasonFinaleEpisodeNumber`/`resolveSeriesFinaleSeasonNumber`/
  `airedEpisodeCount`/`latestAiredSeasonNumber`, decidido em conversa antes de implementar, no mesmo
  dia da mudança de `runtimeMinutes` acima). Antes, omitir esses campos sem já existir um finale
  conhecido no banco (`Content.isSeasonFinale`/`isSeriesFinale`) sempre resultava em `400` — a
  documentação orientava o cliente a derivar o valor sozinho de
  `ContentDetailsDTO.seasons[].airedEpisodeCount`. Como o bulk já busca `TmdbClient.getSeasonFullDetails`
  de toda temporada envolvida, incondicionalmente, por causa do `runtimeMinutes` acima, calcular
  `airedEpisodeCount` (quantos `episodes[]` têm `airDate` não-futuro) a partir dessa mesma resposta é
  gratuito pra `finaleEpisodeNumber` (`SEASON`) e pra cada entrada de `seasonFinaleEpisodeNumbers`
  (`SERIES`) — nenhuma chamada nova ao TMDB. Já `finaleSeasonNumber` (`SERIES`) precisa de uma
  chamada nova, `TmdbClient.getTvFullDetails`, que o bulk não fazia antes — resolvida como a maior
  temporada (excluindo a 0/especiais) com `airDate` não-futuro em `seasons[]`. Diferente do
  `runtimeMinutes` (removido do request), esses três campos continuam aceitos como valor explícito.
  Se a derivação do TMDB também não encontrar nenhum episódio/temporada lançado (série anunciada mas
  ainda não estreada) e nenhum valor explícito foi enviado, continua `400`, mesma mensagem de antes.
  `bulkLogSeries` foi reestruturado pra buscar cada temporada do TMDB uma única vez (guardada num mapa
  local reaproveitado pelas duas passadas — contagem total e criação — do método), em vez de arriscar
  buscar a mesma temporada duas vezes.
  - **A derivação automática do TMDB passou a ter prioridade sobre o valor explícito do cliente, e um
    valor explícito usado como fallback é validado contra a contagem real que o TMDB já retornou na
    mesma chamada** (invertido em 2026-09-03, no mesmo dia de `ContentServiceImpl.assertExistsOnTmdb`).
    Na versão original acima, "qual episódio/temporada é o finale" era tratado como declaração de
    intenção do cliente — o valor explícito vencia mesmo quando o TMDB já sabia responder sozinho, e
    nunca era comparado contra a contagem real de `episodes[]`/`seasons[]` que a mesma resposta do TMDB
    já trazia. Isso permitia, por exemplo, `finaleEpisodeNumber: 100` numa temporada real de 10
    episódios — o backend criava 100 `Content` do tipo `EPISODE`, a maioria fake, sem reclamar. A ordem
    de resolução agora é: (1) finale já confirmado no banco (`Content.isSeasonFinale`/`isSeriesFinale`)
    sempre vence, sem consultar cliente nem TMDB; (2) senão, tenta derivar do TMDB
    (`airedEpisodeCount`/`latestAiredSeasonNumber`) — se o TMDB souber responder (`>= 1`), esse valor é
    usado e o valor explícito do cliente é ignorado; (3) só quando o TMDB não souber responder (série
    anunciada mas ainda não estreada, ou indisponível) o valor explícito entra em jogo — e, quando
    usado, é validado contra `realSeasonEpisodeCount`/`realSeasonCount` (contagem de
    `episodes[]`/`seasons[]` que o TMDB retornou na mesma chamada, independente de `airDate`),
    rejeitando com `400` um valor que ultrapasse essa contagem quando ela for conhecida (`> 0`). Pra
    `SEASON`, isso não custa nenhuma chamada nova ao TMDB (`seasonDetails` já é buscado
    incondicionalmente antes de `resolveSeasonFinaleEpisodeNumber` ser chamado). Pra `SERIES`
    (`resolveSeriesFinaleSeasonNumber`), `TmdbClient.getTvFullDetails` passou a ser chamado
    incondicionalmente (antes só quando o valor vinha omitido) — mas, deliberadamente, só bloqueia com
    `TmdbUnavailableException` (`502`) quando o TMDB está indisponível **e** nenhum valor explícito foi
    enviado; se o cliente mandou um explícito, o bulk segue confiando nele (sem checagem de teto, já
    que não há contagem real disponível pra comparar) mesmo com o TMDB fora do ar — preserva a
    resiliência que a versão anterior já tinha pra esse caso, evitando transformar um caminho que antes
    não precisava do TMDB numa dependência rígida dele.
- **A numeração real controla os finais de temporada no lote** (`DiaryEntryServiceImpl.resolveSeasonFinaleEpisodeNumber`) —
  com datas utilizáveis, usa os números dos episódios lançados até a data de corte. Sem datas, usa o
  final persistido ou o limite explícito dentro das coordenadas conhecidas. A numeração esparsa
  preserva os episódios que o TMDB informa e não preenche lacunas. Temporada 0 pode ser registrada
  diretamente, sem produzir uma conclusão derivada.
- **`MAX_BULK_EPISODES` (`POST /diary/bulk`) é um teto flexível de 2000 episódios, não mais um limite
  rígido de 100** (`DiaryEntryServiceImpl.MAX_BULK_EPISODES`/`bulkLogSeason`/`bulkLogSeries`, alterado
  em 2026-09-03). O valor original de 100 rejeitava até séries comuns de porte médio (uma série com 5
  temporadas de ~24 episódios já soma mais de 100 no total). Acima de 2000, em vez de rejeitar
  incondicionalmente, o backend verifica a contagem real de episódios no TMDB antes de decidir: pra
  `SEASON`, compara com `TmdbSeasonFullDetails.episodes().size()` (já buscado para outras validações
  do bulk); pra `SERIES`, faz uma chamada adicional (cacheada) a `TmdbClient.getTvFullDetails` e
  compara com `number_of_episodes`. Se a contagem pedida bate com o TMDB (ou é menor), o bulk
  prossegue sem teto superior algum — cobre séries genuinamente longas (novelas diárias, animes de
  centenas/milhares de episódios). Se não bate (ou o TMDB não informa `number_of_episodes`), `400`
  com mensagem indicando que a contagem não pôde ser verificada — fecha a brecha de um cliente
  inflar `finaleEpisodeNumber`/`seasonFinaleEpisodeNumbers` explicitamente muito além do que a série
  realmente tem. Esse caminho de verificação só é acionado quando o valor pedido vem de um override
  explícito acima do teto — o caminho auto-derivado do TMDB (sem override) já é sempre baseado em
  dado real do TMDB, então nunca ultrapassa o que o próprio TMDB reportaria.
- **`watchedDate` passou a ser validado no servidor — nunca no futuro (`POST /diary`,
  `POST /diary/bulk`, `PATCH /diary/{id}`), e nunca antes da data de lançamento do último episódio
  logado (só `POST /diary/bulk`)** (`DiaryEntryServiceImpl.assertWatchedDateNotInFuture`/
  `assertWatchedDateNotBeforeRelease`, decidido em conversa antes de implementar, mesmo dia das duas
  mudanças acima). Antes, os dois eram documentados como responsabilidade só do cliente ("neither rule
  is validated server-side"), já que `Content` nunca guarda data de lançamento e validar exigiria
  consultar o TMDB a cada escrita. A checagem "não no futuro" não depende de TMDB (só
  `LocalDate.now()`), então virou grátis nos três endpoints de escrita de `watchedDate`, aplicada o
  quanto antes em cada um (antes de qualquer chamada ao `ContentService`/TMDB, inclusive antes da
  checagem de tipo em `POST /diary/bulk`). Já "não antes do lançamento" só ficou possível pra
  `POST /diary/bulk` (`SEASON`/`SERIES`) — reaproveita a mesma resposta de
  `TmdbClient.getSeasonFullDetails` já buscada pro `runtimeMinutes`/derivação de finale acima, sem
  chamada nova; comparado só contra o último episódio efetivamente logado no lote
  (`DiaryEntryServiceImpl.episodeAirDate` no `finaleEpisodeNumber` da `SEASON`, ou no `finaleEpisodeNumber`
  da última temporada da `SERIES`), não contra todo episódio individualmente — como episódios de uma
  temporada/série vão ao ar em ordem cronológica, o último cobre a checagem de todos os anteriores.
  `POST /diary`/`PATCH /diary/{id}` (filme, episódio avulso fora do bulk) passaram a ter a mesma
  checagem em 2026-09-03 (`DiaryEntryServiceImpl.resolveReleaseDate`, fecha o gap documentado acima) —
  `MOVIE` via `TmdbClient.getMovieFullDetails`, `EPISODE` via `TmdbClient.getSeasonFullDetails` (contra
  o `airDate` do episódio específico sendo logado, não do finale do lote). Diferente do bulk, aqui a
  chamada TMDB passou a ser feita **sempre**, mesmo quando o `Content` já existe e não precisaria de
  nenhuma chamada por outro motivo — troca deliberada de custo (uma chamada TMDB cacheada a mais por
  log de filme/episódio avulso, cara só na primeira vez por chave+idioma) por essa validação existir
  nesses dois caminhos, que antes nunca pagavam nenhum custo de TMDB pra conteúdo já referenciado.
  `SEASON`/`SERIES` não passam por essa checagem em `PATCH /diary/{id}` (`resolveReleaseDate` devolve
  `null` pra esses dois tipos) — são marcadores sintéticos de conclusão, sem uma data de lançamento
  própria que faça sentido validar. Episódio/filme sem `airDate`/`releaseDate` parseável no TMDB (dado
  ausente/malformado) simplesmente não é checado, mesma filosofia de degradar sem bloquear usada em
  `airedEpisodeCount`/`ContentDetailsServiceImpl.parseDate`.
- **`isSeasonFinale`/`isSeriesFinale` deixaram de ser client-supplied em `POST /diary` (episódio avulso
  fora do bulk) em 2026-09-03 — o backend deriva as duas do TMDB reaproveitando a mesma chamada
  `getSeasonFullDetails` da regra acima** (`DiaryEntryServiceImpl.withDerivedEpisodeFinaleFlags`/
  `deriveSeriesFinaleFlag`) — fechando, pra esse endpoint, a exceção nº1 documentada em `CLAUDE.md` §
  Avoid ("ainda client-supplied — as únicas duas das seis que são"). Mesma filosofia já usada em
  `POST /diary/bulk` (`resolveSeasonFinaleEpisodeNumber`/`resolveSeriesFinaleSeasonNumber`, ver regra
  acima): se o TMDB souber quantos episódios da temporada já foram ao ar (`airedEpisodeCount >= 1`), o
  valor derivado (`episódio logado == último episódio exibido`) sempre vence e qualquer valor enviado
  pelo cliente é descartado — inclusive um `true` explícito que o TMDB contradiga. Só quando o TMDB não
  souber responder (`airedEpisodeCount == 0` — temporada anunciada mas sem episódios exibidos ainda, ou
  indisponível) o valor enviado pelo cliente é preservado sem alteração, mesmo fallback do bulk pro
  mesmo cenário. `isSeriesFinale` só é derivado quando `isSeasonFinale` também é verdadeiro (mesma
  temporada precisa ser, ao mesmo tempo, a finale da temporada **e** a última temporada já exibida da
  série, via `TmdbClient.getTvFullDetails`/`latestAiredSeasonNumber` — chamada TMDB adicional, feita só
  nesse caso). `POST /contents/reference` (registro direto de referência, fora do fluxo de diário) não
  foi alterado — continua aceitando as duas flags como client-supplied, é o único ponto de entrada
  genuinamente "client-supplied" que sobra pras duas. `POST /diary/bulk` e `PATCH /diary/{id}` também
  não foram alterados por essa mudança — o primeiro já derivava as duas flags por conta própria desde
  antes; o segundo não recebe conteúdo novo (só edita uma `DiaryEntry` já existente), então não há flag
  de finale pra (re)derivar ali.
- **"Assistido com" (`WatchCompanion`, tabela nova `watch_companions`) marca pessoas que o usuário
  assistiu aquele conteúdo junto — escopado por passada, não por usuário+conteúdo** (`DiaryEntry.watchedWith`
  em `POST /diary`, `POST /diary/bulk` e `PATCH /diary/{id}`, `DiaryEntryServiceImpl.validateCompanions`/
  `saveCompanions`/`loadWatchedWith`) — feature nova, fora do escopo original de `openapi.yaml`/
  `database-schema.html`/`development-stages.md`, desenhada em conversa antes de implementar. Cada
  `DiaryEntry` (cada `watchNumber`) tem seu próprio conjunto de companions; reassistir sozinho depois
  não herda nada da passada anterior, mesmo padrão de todo o resto de `DiaryEntry` (score, comment,
  watchNumber já são todos por-passada).
  - **Só pode marcar quem o próprio dono segue, com status `ACCEPTED`** — `400` caso contrário
    (`"watchedWith can only include users you follow"`), checado contra `FollowerRepository`, mesma
    regra padrão usada em toda visibilidade do projeto. Marcar a si mesmo também é `400`
    (`"watchedWith cannot include yourself"`). Não importa se a pessoa marcada segue o dono de volta —
    a checagem é unidirecional. Ids duplicados na lista são deduplicados silenciosamente, não rejeitados.
  - **Sem consentimento, sem notificação, sem visibilidade reversa** — decidido em conversa
    conscientemente: a pessoa marcada nunca é avisada, não precisa aceitar, e a marcação nunca aparece
    em nenhum lugar do perfil/diário dela — só existe do lado de quem marcou, visível a quem já pode ver
    aquela `DiaryEntry` (mesma regra padrão de visibilidade, sem checagem extra).
  - **Bulk (`POST /diary/bulk`) aplica a mesma lista, validada uma única vez, a todo episódio criado
    naquela chamada** (`createDiaryEntriesInBulk` valida antes do loop, propaga por
    `bulkLogSeason`/`bulkLogSeries`/`bulkLogEpisode`) — não existe personalização por episódio dentro
    de um mesmo bulk.
  - **`PATCH /diary/{id}` substitui a lista inteira, não faz merge — `null` não mexe, qualquer lista
    (mesmo vazia) apaga tudo e regrava** (`DiaryEntryServiceImpl.updateDiaryEntry`, delete-then-insert
    via `WatchCompanionRepository.deleteByDiaryEntryId` seguido de `saveCompanions`) — mesma semântica
    de "campo nulo = não mexe" já usada pelos outros campos de `DiaryEntryUpdateDTO`, mas como
    `watchedWith` é uma lista, "não mexe" e "lista vazia" precisam ser estados distintos (`null` vs
    `List.of()`), diferente de `comment`/`score` onde não há essa ambiguidade.
  - **`GET /feed` reaproveita `watchedWith` sem query nova** — `FeedServiceImpl` já faz o mesmo batch
    load (`WatchCompanionRepository.findByDiaryEntryIdIn`) usado em `getDiaryEntries`/
    `getReviewsForContent`, só que sobre a página de `DiaryEntry` que o feed já buscou; `DROPPED`/
    `TOP5_UPDATE` nunca carregam `watchedWith` (`null`), já que a marcação é exclusiva de `DiaryEntry`.
  - **`ON DELETE CASCADE` no FK de `diary_entry_id`, sem código de limpeza explícito** — apagar um evento individual ou limpar todos os episódios da série também remove os `WatchCompanion` associados.
  - **`ON DELETE CASCADE` também no FK de `user_id` (`fk_watch_companions_user`), desde
    `V44__add-cascade-delete-to-watch-companions-user-fk.sql` (2026-09-05)** — a tabela nasceu
    (`V35`) sem cascade nesse FK, a única das 15+ FKs pra `users` no schema inteiro sem ela; um usuário
    marcado como companion no diário de outra pessoa (sem nunca ter logado nada no próprio diário) não
    conseguia `DELETE /users/me` — a constraint barrava o delete e virava `500` genérico, já que
    `UserServiceImpl.deleteAccount` não trata `DataIntegrityViolationException`. Corrigido via migration
    adicionando o cascade, em vez de tratar a exceção no service — se um dos dois participantes do
    "assistimos juntos" some, o registro de companion sozinho não faz sentido de domínio de qualquer
    forma, mesmo raciocínio já aplicado ao FK de `diary_entry_id`.
- **`content` é imutável depois de criada a entrada** — `PATCH /diary/{id}` (`DiaryEntryUpdateDTO`) não
  aceita `content`; para logar um conteúdo diferente é preciso criar uma nova entrada, não editar a
  existente.
- **Não existe entidade `Rating`/review separada**: logar, avaliar (`score` 1–10) e comentar
  (`comment`) um conteúdo são a mesma ação — `score` e `comment` são opcionais na própria `DiaryEntry`,
  então dá pra logar um "assisti" sem nota nem review. A nota "atual" de um usuário para um conteúdo é a
  da `DiaryEntry` mais recente daquele par, não uma média — um rewatch com nota diferente simplesmente
  substitui a anterior para efeitos de exibição.
- **Reassistir não é bloqueado**: não há checagem de unicidade usuário+conteúdo em `DiaryEntry` — o
  mesmo par pode ter quantas entradas quiser (cada rewatch é uma linha nova).
- **`findByUserIdWithFilters` precisa de `CAST(... AS date)` explícito na checagem `IS NULL` de
  `watchedDateStart`/`watchedDateEnd`, senão o Postgres rejeita a query inteira** — descoberto em
  2026-08-27 ao rodar a suíte pela primeira vez contra um Postgres real (Docker indisponível até então
  nesta sessão). `(:watchedDateStart IS NULL OR d.watchedDate >= :watchedDateStart)` gera dois
  parâmetros JDBC posicionais distintos pro mesmo parâmetro nomeado (um por ocorrência no texto da
  query); o que aparece **só** dentro de `IS NULL` (sem nenhuma outra ocorrência tipada na mesma query)
  não dá ao Postgres contexto suficiente pra inferir o tipo na fase de `Parse` do protocolo estendido,
  e a query falha com `could not determine data type of parameter $N` — mesmo com um valor `LocalDate`
  não-nulo de verdade sendo passado em runtime (o erro é de preparação da query, não do valor). Afeta
  todo `GET /users/{id}/diary` com `year`/`dateFrom`/`dateTo` informado — quebrado desde o commit que
  introduziu esses filtros até esta correção. `:type`/`:hasReview` não sofrem do mesmo problema (String/
  Boolean resolvem sem erro nesse mesmo padrão); só os dois parâmetros `LocalDate` precisaram do `CAST`.
- **Filtros de `getDiaryEntries` usam `watchedDate`, não `createdAt`** — uma entrada sem `watchedDate`
  preenchido nunca aparece em nenhum filtro de data (`year`, `dateFrom`/`dateTo`), mesmo que tenha sido
  criada naquele período. `year` é um atalho pra `dateFrom=01/01`/`dateTo=31/12` do mesmo ano, resolvido
  antes de decidir a query — combinar `year` com `dateFrom`/`dateTo` explícitos é `400`
  (`DiaryEntryServiceImpl.getDiaryEntries`). `type` e `hasReview` são filtros independentes, aplicáveis
  junto com qualquer combinação de data; `hasReview` compara `comment IS NOT NULL`/`IS NULL`. Com
  `includeCompletions=false`, `DiaryEntryReadRepository.findPage` pagina eventos persistidos e ordena
  pela data assistida efetiva, depois por `watchedAt` quando há horário e por `createdAt`/ID para
  desempates. Com `includeCompletions=true`, a ordenação e paginação usam a timeline combinada de
  `DiaryViewServiceImpl.getView`.
- **`GET /users/{userId}/diary` combina eventos e conclusões quando `includeCompletions=true`**
  (`DiaryEntryServiceImpl.getDiaryTimeline`, `DiaryViewServiceImpl.getView`) — a página é selecionada
  sobre a timeline única antes do enriquecimento visual. Eventos persistidos continuam com `DiaryEntry`
  e o card completo; conclusões SERIES/SEASON são projeções, usam `completionKey` e cards TMDB próprios
  e nunca criam linhas `DiaryEntry`. `type=SERIES|SEASON` e `seriesTmdbId` filtram as conclusões pela
  série relacionada. `includeCompletions=false` mantém a resposta legada somente com eventos MOVIE/EPISODE.
- **A timeline de `/users/{id}/diary/view` ordena pelo momento assistido** (`DiaryViewRepositoryImpl.findPage`/`findGroupedCandidates`, `DiaryViewGroupingSql.order`/`afterNewest`) — `NEWEST` e `OLDEST` priorizam `orderedAt`, que preserva `watchedAt` quando disponível, usa `watchedDate` à meia-noite UTC para eventos somente com data e recorre ao momento de gravação quando a data assistida também falta. `orderedAt` empata para uma conclusão e o evento que a ancora; `createdAt`/ID dessa âncora desempata antes da classificação por tipo, deixando a conclusão primeiro em `NEWEST` e depois no evento assistido que a completou. A data de apresentação não pode adiantar o evento numa comparação com timestamps iguais. Filtros `seriesTmdbId` aplicam-se antes da paginação e, nos modos `RATING_DESC`/`RATING_ASC`, a nota vem primeiro, sem nota fica por último e a cronologia desempata. A mesma ordem vale para páginas regulares, agrupadas e páginas com cursor agrupado. O cursor usa a versão `v5`; cursores anteriores são rejeitados.
- **Dono do recurso em `PATCH`/`DELETE` é resolvido por `userId` batendo, não por dono explícito na
  URL** (`findOwnedEntry`) — tentar editar/apagar a entrada de outro usuário devolve `404` ("Diary entry
  not found"), não `403`, para não revelar que o recurso existe e pertence a outra pessoa (mesmo padrão
  usado em `Top5EntryServiceImpl.removeEntry`).
- **`DiaryEntry` persiste somente eventos MOVIE/EPISODE** (`DiaryEntryServiceImpl.createDiaryEntry`, `createDiaryEntriesInBulk`, `DiaryWatchCommandServiceImpl.recordPrepared`, migration V82) — o bulk de SERIES/SEASON cria eventos EPISODE e retorna descritores de conclusão calculados; as linhas de conclusão em `/diary/view` vêm de projeções derivadas, não de DiaryEntry.
- **A versão de uma projeção é comparada com o marcador do mesmo escopo** (`DiaryCompletionServiceImpl.publish`, `DiaryViewRepositoryImpl`, `DiaryCompletionProjectionRepository`, `ProfileSummaryQueryRepository`) — projeção SERIES usa a versão do marcador da série e coincide com `UserSeriesHistoryState.scheduleVersion`; projeção SEASON usa a versão do marcador daquela temporada, que pode diferir da versão global da série. Ambos os tipos ainda exigem marcador completo da região/idioma preferidos, revisão calculada atual e validade futura.
- **GET do diário repara agendas de temporada sem esperar pelo TMDB** (`DiaryCompletionServiceImpl.refreshDiaryViewScopes`, `CalendarScheduleRefreshService.refreshSeasonInBackground`) — o caminho de leitura recalcula conclusões com snapshots persistidos. Quando faltam evidências, mantém os eventos de episódio na resposta, omite conclusões não comprovadas, consulta até 32 candidatas em páginas rotativas por dono e admite até quatro reparos novos por leitura. O processo limita a 32 reparos em andamento ou na fila e cada agenda com falha espera um minuto antes de nova tentativa. Quando faltam vagas, a próxima leitura retoma pela primeira candidata que ficou sem avaliação. Agendas que já estão em andamento ou em espera por falha são ultrapassadas normalmente. As conclusões, os reparos de calendário e a disponibilidade de episódios no progresso usam a data UTC. O reparo busca sem cache os detalhes da temporada e o resumo da série para validar a mesma contagem. Falha ou agenda parcial não vira conclusão nem erro 502; leituras seguintes aproveitam o calendário reparado. Ao descobrir uma passada de temporada completa, a projeção SERIES também é recalculada quando a agenda local provar sua completude. Mudanças de região/idioma invalidam a validade dos estados de conclusão; a publicação confere as preferências atuais para impedir que uma leitura concorrente restaure uma projeção do locale anterior. A página SEASON usa o estado já resolvido para o card da mesma temporada, para raiz e card apresentarem o mesmo `watchStatus`. Escritas de rating/review ainda exigem agenda válida no fluxo síncrono de elegibilidade.
- **O planner de bulk retoma a passada elegível mais baixa que ainda falta** (`DiaryEntryServiceImpl.buildBulkPassPlan`, `bulkLogSeason`, `bulkLogSeries`) — cada passada considera a presença de coordenadas reais `(seasonNumber, episodeNumber)` em `watchNumber`; quando todas as passadas estão completas, uma nova chave idempotente inicia `MAX + 1`. A checagem B2 calcula apenas descritores de conclusão da resposta. O cálculo por `minEpisodeWatchCount`/`minSeasonWatchMax` continua restrito à retração de linhas históricas no lado da exclusão.
- **Excluir um evento individual remove somente aquele evento** (`DiaryEntryServiceImpl.deleteDiaryEntry`) — apagar MOVIE/EPISODE não remove eventos irmãos nem uma conclusão derivada; se houver `ExternalImportLink`, o vínculo vira TOMBSTONE para que uma reimportação não recrie o evento. A projeção de conclusão é invalidada para recomputação.
- **Conclusões SERIES/SEASON não têm DiaryEntry próprio** — aparecem na tela unificada via `DiaryCompletionProjection`; IDs de conclusão não são graváveis nem podem receber likes/comentários como uma entrada de diário.
- **Histórico só de episódios recupera as conclusões** (`DiaryCompletionServiceImpl`): depois de confirmar todos os episódios de uma passada com o calendário vigente, a publicação cria a referência faltante de temporada ou série junto com a projeção. Quando uma temporada concluída indica que vale conferir uma série sem calendário completo, a leitura geral do diário agenda até duas verificações de série em segundo plano, no mesmo limite de 32 tarefas compartilhado com os reparos de temporada. A série só aparece quando a cobertura do calendário completo é confirmada.
- **Reparos pendentes priorizam atividade recente e retomam da última temporada examinada** (`DiaryCompletionServiceImpl.scheduleMissingSeasonRepairs`): a ordenação usa a última visualização da temporada, com desempate por série e número da temporada. A próxima leitura retoma pela posição desses dados na fila, preservando as candidatas ainda não examinadas quando outras já foram reparadas.
- **Temporada anunciada sem episódios fica fora da passada atual da série** (`CalendarCompletionScopeLoader.loadPersistedSeries`): o calendário precisa confirmar contagem zero e não pode conter episódios presentes daquela temporada. A regra preserva a exigência de pelo menos um episódio regular lançado e não produz conclusão para a temporada vazia.
- **`DELETE /diary/series/{seriesTmdbId}` apaga TODAS as passadas de uma série de uma vez, sem
  (`DiaryEntryServiceImpl.deleteAllDiaryEntriesForSeries`) — remove todos os DiaryEntry EPISODE do usuário para a série, em todas as passadas, além de assertions importadas do mesmo escopo e opiniões inline dos eventos apagados. Vínculos de importação viram TOMBSTONE; ContentRating e ContentReview independentes permanecem. Idempotente; reutiliza o bucket de rate limit de `POST /diary/bulk`.
- **Bulk logging de temporada/série é limitado a 2000 episódios** (`DiaryEntryServiceImpl.MAX_BULK_EPISODES`). Só aceita comandos `SEASON`/`SERIES`; valida os dados de finale e a data de corte do TMDB antes de persistir qualquer evento. A mesma `watchedDate` vale para todos os eventos. Uma `Idempotency-Key` replaya o resultado completo; chave nova retoma a menor passada incompleta ou inicia a próxima quando todas estão completas. A resposta contém somente DiaryEntry EPISODE efetivamente criadas e descritores de conclusão derivados, nunca uma linha/UUID fictícia de série ou temporada.
- **Bulk exclui episódios após a data efetiva de corte e retoma a passada incompleta mais baixa, em vez de sempre abrir uma passada nova** (`DiaryEntryServiceImpl.buildBulkPassPlan`/`bulkEpisodeNumbers`/`airedEpisodeNumbers`, 2026-09-22) — a data de corte é `watchedDate` quando informado, senão a data atual (`LocalDate.now()`); qualquer episódio cuja `airDate` do TMDB seja posterior a esse corte nunca é incluído no bulk, evitando logar conteúdo "futuro" em relação à data que o usuário está registrando. Entre os episódios elegíveis, o planner (`BulkPassPlan`) agrupa o histórico existente do usuário por `watchNumber` e escolhe, como alvo da chamada, o primeiro `watchNumber` positivo cujo conjunto de episódios elegíveis já presentes **não** é igual ao conjunto completo — ou seja, retoma a passada mais baixa ainda incompleta, preenchendo só os episódios que faltam nela. Quando todas as passadas existentes já estão completas (ou não existe nenhuma), o alvo passa a ser a próxima passada nova (`MAX + 1`), criando uma passada inteira do zero — esse é o único caso em que o comportamento coincide com "cada episódio ganha uma passada fresca" (comportamento antigo, válido só nesse caso específico, não em geral). Um `SERIES` bulk usa um único `BulkPassPlan` computado sobre todos os episódios elegíveis de todas as temporadas, garantindo uma passada-alvo consistente entre temporadas.
- **Um bulk histórico não sobrescreve a metadata do finale real conhecido** (`DiaryEntryServiceImpl.resolveBulkEpisodeReference`) — se o corte por `watchedDate` deixa de fora o finale real já registrado, o último episódio elegível ainda pode ser incluído como evento, mas não recebe flags `isSeasonFinale`/`isSeriesFinale` que contradigam o finale global existente. O bulk não cria DiaryEntry de temporada/série; conclusões são calculadas das coordenadas dos episódios e expostas por `/diary/view`.
- **O progresso do usuário lista todas as séries iniciadas por eventos EPISODE** (`SeriesProgressReadRepository.findStartedCandidatesByUserId`, `DiaryEntryServiceImpl.getSeriesInProgress`) — ao menos um episódio regular assistido inclui a série, mesmo quando há conclusão SERIES atual ou `DroppedEntry` SERIES. Temporadas especiais não iniciam uma série. A Home continua usando `findCandidatesByUserId`, que filtra conclusões atuais e séries abandonadas para montar somente candidatas a continuar assistindo. `SeriesProgressAssembler.splitCompletedSeasonProgress` separa temporadas cujo `watchedPercentage` seja 100: elas saem de `seasonProgress` e aparecem em `completedSeasonProgress`; porcentagem null permanece em `seasonProgress` porque o total lançado é desconhecido. A contagem considera coordenadas distintas `(season, episode)`, sem aumentar com rewatch. Runtime assistido permanece null se algum episódio assistido da temporada não tem runtime conhecido. Total, percentual, temporadas e runtime dependem do snapshot de episódios lançados e das regras de ordenação descritas nesta seção.
- **Totais do progresso do usuário incluem todas as séries iniciadas** (`SeriesProgressReadRepository.findStartedGlobalTotalsByUserId`) — episódios regulares concluídos e séries marcadas como dropped continuam nos totais; especiais e rewatches não aumentam as contagens.
- **A Home consulta as candidatas em lotes pela ordem da última visualização** (`DiaryEntryServiceImpl.getHomeNextEpisodeCandidates`): a leitura usa a última candidata do lote para continuar, preservando a ordem e evitando repetir ou pular séries quando a atualização do progresso altera sua elegibilidade. A consulta encerra após preencher a prévia.
- **A seleção de candidatas da Home valida toda a evidência da conclusão** (`SeriesProgressReadRepository.findCandidatesByUserId`) — série só é removida quando `history_revision` da projeção coincide com `history_revision` e `computed_revision` do estado, `schedule_version` coincide, ambas as validades são futuras e há marcador SERIES completo sem temporada para a região/idioma preferidos, com `scope_version` correspondente. Evidência expirada, incompleta, ausente ou de outra agenda mantém a série como candidata; `DroppedEntry` SERIES a remove.
- **O corte V82 preserva reviews escritas com contexto antigo** (`V82__restrict-diary-to-watch-events.sql`) — apaga `LEGACY_ACTIVITY` e as referências sociais/moderação/importação associadas; `WRITTEN_REVIEW` permanece com comentários, curtidas, denúncias, notificações e vínculo de importação, e `context_kind=LEGACY` passa a `UNKNOWN` antes da constraint.
- **Reviews de conteúdo usam a fonte canônica por tipo** (`GET /contents/{contentId}/reviews`) — MOVIE/EPISODE usam comentários de DiaryEntry; SERIES/SEASON usam ContentReview escritas. Em ambos os casos a visibilidade, bloqueio, paginação e contagem são aplicados antes de formar a página; `404` se o Content não existe. `ContentStats` também separa as fontes: notas/plays de eventos para MOVIE/EPISODE, ContentRating atual e projeções de conclusão para SERIES/SEASON.

### Regras da resposta detalhada e dos snapshots

> Regra vigente: séries com total lançado positivo e progresso global de 100% ficam depois de todas as demais, independentemente de `sortBy`; o critério escolhido e `direction` ordenam os dois grupos antes da paginação. `lastWatchedDate` é apenas o critério padrão. A ordenação aceita `sortBy=LAST_WATCHED`, `LAST_RELEASED`, `REMAINING_EPISODES` ou `REMAINING_RUNTIME`, com `direction=ASC` ou `DESC`, e desempate final por `seriesTmdbId ASC`.

- `series_progress_metadata` guarda o agregado da série e `series_progress_season_metadata` guarda os agregados por temporada. Um snapshot é considerado fresco somente quando `refreshedAt` é hoje e `runtimeVerifiedAt` não é nulo; nessa situação, `GET /users/{userId}/series-in-progress` não chama o TMDB. A página solicitada atualiza os snapshots ausentes ou vencidos de forma síncrona. Fora da página, `SeriesInProgressAggregateDTO` usa os snapshots persistidos e a atualização ocorre em segundo plano, com uma atualização por série de cada vez. Se a atualização da página alterar o grupo de conclusão ou o valor usado pela ordenação selecionada, a leitura recalcula a ordem.
- Snapshot stale é servido imediatamente enquanto o refresh único roda em segundo plano; ao persistir uma nova carga, as linhas antigas de `series_progress_season_metadata` são removidas e descarregadas antes das novas linhas serem inseridas, preservando a unicidade `(seriesTmdbId, seasonNumber)`.
- Se o TMDB falha e existe snapshot válido, a leitura continua usando o snapshot. Sem snapshot válido, a falha retorna `502`; a falha transitória não é persistida como snapshot. Runtime incompleto não é inventado: `totalKnownRuntime` e `remainingRuntimeMinutes` permanecem `null`.
- `aggregate` e `totalElements` são calculados sobre todas as séries iniciadas antes do recorte da página, inclusive concluídas, abandonadas e com `watchedPercentage=100`. `sortBy` aceita `LAST_WATCHED`, `LAST_RELEASED`, `REMAINING_EPISODES` e `REMAINING_RUNTIME`; `direction` aceita `ASC` e `DESC`; o desempate final é `seriesTmdbId ASC`. A temporada 0, temporadas regulares sem episódio lançado positivo e temporadas com `watchedPercentage=100` ficam fora de `seasonProgress`.
- A apresentação da página é enriquecida sem persistência de metadados TMDB: `seriesTitle` e `seriesPosterPath` vêm do detalhe da série no idioma preferido do usuário, `lastWatchedEpisodeTitle` vem das coordenadas de `lastWatchedSeasonNumber`/`lastWatchedEpisodeNumber`, e `nextEpisode` é o primeiro episódio regular não assistido em ordem de temporada/episódio. Temporadas já completas são puladas, a temporada 0 é ignorada, episódios futuros podem aparecer com `availableToWatch=false` e uma falha opcional de apresentação deixa os campos enriquecidos nulos sem descartar o progresso numérico. O resolver reutiliza as coordenadas assistidas carregadas em lote e o cache Caffeine; não cria `Content` durante o GET.
- O envelope paginado expõe somente `backdropPath` da primeira série em `content`, reutilizando o detalhe TMDB já carregado pela apresentação. Página vazia, série não encontrada ou backdrop ausente resulta em `null`; o caminho permanece cru, sem URL ou fallback para poster.

## UserList

- **Modelos de leitura visuais aditivos** (`UserListController.getMyListView`/
  `getUserListView`/`getDiscoverListView`, `UserListViewServiceImpl.getView`): MY aceita
  OWNED, LIKED e ALL (source omitido vira ALL); ALL combina listas próprias e curtidas com
  `OR EXISTS`, evitando duplicatas quando uma lista própria também foi curtida. USER exige perfil
  visível (público, próprio ou seguido ACCEPTED), depois aplica visibilidade individual
  PUBLIC/FOLLOWERS/PRIVATE. DISCOVER retorna somente PUBLIC. `source` não faz parte dos filtros
  de USER; `source` e `owner` não fazem parte dos filtros de DISCOVER. Como essas rotas não vinculam
  esses query params no controller, valores enviados são parâmetros desconhecidos e ignorados pelo
  Spring MVC, sem resposta 400 por esse motivo.
  Os filtros de nome, tipo e gênero são aplicados na query antes de ordenar e paginar.
- **Filtros diretos** (`UserListViewRepositoryImpl.predicates`): MOVIE/SERIES/SEASON/EPISODE
  e gênero examinam somente itens de conteúdo imediatamente na lista. LIST seleciona listas que
  têm `childListId`; não procura conteúdo recursivamente nas listas filhas. Gênero é comparado sem
  diferenciar maiúsculas/minúsculas.
- **Preview e visibilidade aninhada** (`UserListViewServiceImpl.nestedPreviews`): o card inclui no
  máximo cinco previews de conteúdo e cinco nestedListPreviews. Uma lista filha só aparece se for
  visível ao viewer; listas privadas de terceiros e listas FOLLOWERS sem relação aceita são omitidas.
  O card leva `UserPreviewDTO` do dono, inclusive `profilePicture`; `ownedByMe`, `likedByMe`, contagens,
  visibilidade e itemScope são calculados para a lista e o viewer da requisição.
- **Ordenação e paginação dos modelos visuais** (`UserListViewServiceImpl.validateAndBuild`,
  `UserListViewSort.fromApiValue`, `PageRequestFactory.build`): sortBy aceita name, likesCount,
  itemsCount, commentsCount, updatedAt e rank; updatedAt/rank só em MY + OWNED. sortDirection
  é validado independentemente e só aceita asc/desc. A página aceita null/0 como primeira,
  valores positivos como 1-based e rejeita negativos. size ausente usa 10; 1–9 retorna 400 e
  valores acima de 10 são limitados a 10. Empates recebem desempate por UUID.
- **Montagem de cards** (`UserListViewServiceImpl.previewCards`, `UserListViewAssembler.assemble`,
  `ContentCardAssembler.assemble`): uma página contém no máximo dez listas e cada card resolve até
  cinco posições de conteúdo com BASIC_METADATA. Respostas não incluem watchedPercentage nem
  totalRuntimeMinutes; `GET /lists/{listId}/progress` continua sendo a leitura de progresso. A
  montagem não usa ContentDetailsDTO; metadata pode reutilizar cache/single-flight do resolver.
  Resoluções ausentes rodam pelo executor dedicado de oito threads, com fila limitada a 50 tarefas;
  ao saturar, a tarefa roda na thread que a submeteu. A ordem dos cards segue a ordem das coordenadas.
- **Filtro de gênero dos modelos visuais de lista** (`UserListViewRepositoryImpl.findPage`):
  MOVIE/SERIES usam `Content.genres` da própria referência; SEASON/EPISODE herdam o gênero da linha
  `Content` de tipo SERIES com `tmdb_id` igual ao `series_tmdb_id` do item. Essa herança só consulta
  a referência persistida da série; não grava gêneros em temporadas/episódios nem percorre listas
  filhas. `itemType=LIST` combinado com gênero não encontra resultados. A consulta usa `EXISTS`,
  mantendo uma linha por lista e a mesma semântica na contagem da página.
- **Seleção contextual de temporadas e episódios** (`ContentSelectionController.listSeasons`/
  `listEpisodes`, `TmdbSeriesHierarchyServiceImpl.listSeasons`/`listEpisodes`): includeSpecials
  padrão false; seasonNumber zero é válido e episodeNumber precisa ser positivo. includeUnreleased
  padrão true para criação de listas. Quando falso, episódios sem data ou com data futura são
  omitidos. A seleção para Daily Games chama o mesmo resolver com includeUnreleased=false
  (`DailyGameSearchServiceImpl.listEpisodeEpisodes`), mantendo somente episódios já lançados.
  paths crus de poster/still do TMDB são retornados ou null.
- **Compatibilidade da lista curtida**: `GET /users/me/liked-lists` permanece auto-visão e
  conserva seu contrato e formato legados; a união visual de fontes vive somente em
  `GET /users/me/lists/view`.

- **Visibilidade em três estados por lista, combinada com uma barreira de perfil na listagem** —
  decisão tomada com o usuário em 2026-08-19, substituindo o antigo `isPublic` booleano: `visibility`
  agora é `PUBLIC`/`FOLLOWERS`/`PRIVATE` (`UserListVisibility`, migration `V21`). `GET /users/{userId}/lists`
  (`UserListServiceImpl.getUserLists`) passou a ter duas camadas: primeiro `assertCanViewLists` aplica
  a mesma regra padrão repetida em `Follower`/`FollowedPerson`/`Top5Entry`/`WatchlistEntry`/`DroppedEntry`/
  `DiaryEntry` — perfil do dono privado e viewer não é o dono nem o segue com status aceito → `403`
  pra requisição inteira, antes de olhar qualquer lista. Passada essa barreira, cada lista filtra pela
  própria `visibility`: dono vê tudo (`findByUserId`); qualquer outro viewer vê só `PUBLIC`, mais
  `FOLLOWERS` se de fato seguir o dono com status aceito (`findByUserIdAndVisibilityIn`), nunca
  `PRIVATE`. Isso é diferente do design anterior (só filtro por lista, nunca `403`) — ver `GET /lists/{listId}`
  abaixo pra a outra metade da decisão.
- **`GET /lists/{listId}` (implementado em 2026-08-19) checa a visibilidade só pela própria lista,
  nunca pelo perfil do dono** (`UserListServiceImpl.getUserListById`/`assertListIsVisibleTo`) —
  complementar à barreira de perfil em `GET /users/{userId}/lists`: uma lista `PUBLIC` é acessível
  diretamente por qualquer usuário autenticado mesmo que o perfil do dono seja privado e o viewer não
  o siga (decisão explícita do usuário: "se a lista for pública, ele consegue acessar ela
  diretamente"). `FOLLOWERS` exige seguir o dono com status aceito (ou ser o próprio dono); `PRIVATE`
  só o dono — em ambos os casos negados, `403` ("This list is private"), nunca `404` (a lista existe,
  só não está visível a esse viewer — mesmo espírito de `WatchlistEntryServiceImpl.assertCanViewWatchlist`,
  diferente do `404` usado por `findOwnedList` em `PATCH`/`DELETE`, que protege contra revelar posse).
- **`GET /lists/{listId}` usa o backdrop do primeiro item da página retornada**
  (`UserListServiceImpl.resolveFirstItemBackdropPath`): MOVIE/SERIES usam seu próprio TMDB ID;
  SEASON/EPISODE usam `seriesTmdbId` para resolver o backdrop da série-pai. O resolver compartilhado
  reutiliza o cache de metadata TMDB e retorna o `file_path` cru; página vazia, item aninhado primeiro, imagem
  ausente ou lookup indisponível deixa `backdropPath` null sem descartar a resposta. O valor não é
  persistido em `Content`.
- **`visibility` default `PUBLIC` quando omitido na criação** (`UserListServiceImpl.createUserList`/
  `createUserListWithItems`) — mesma constante usada nos dois métodos, não delegada a um
  `@AfterMapping` no mapper (diferente de `User.isProfilePublic`/`profilePicture` em `UserMapper`),
  porque a entidade tem uma relação `user` que o service já monta direto via builder — ver
  `CLAUDE.md` sobre esse padrão de criação para entidades com FK de dono/alvo.
- **`PATCH /lists/{listId}` é um patch parcial de verdade, `null = não mexe` nesse campo**
  (`UserListServiceImpl.updateUserList`/`applyPatch`, `UserListPatchDTO`) — igual ao padrão de
  `PatchUserDTO`/`UserServiceImpl.applyPatch`: `name`, `description` e `visibility` são todos
  opcionais, só o campo enviado como não-`null` é alterado. Trocado em 2026-08-19 do comportamento
  anterior (reescrita completa reaproveitando `UserListCreationDTO`, que exigia `name` sempre e não
  permitia atualizar só `description`). `name`, se enviado, é `trim()`ado e não pode resultar em
  string vazia (`BadRequestException`) — sem `@NotBlank` no DTO porque `null` (campo omitido) precisa
  passar; a validação de vazio é manual no service, mesmo padrão de `UserServiceImpl.
  validateUsernameLength`. Não existe forma de limpar `description` para `null` via este endpoint uma
  vez definida — mesma limitação de `PatchUserDTO`. `visibility` omitido mantém o valor atual, não
  volta para `PUBLIC` (isso só acontece na criação).
- **Dono do recurso em `PATCH`/`DELETE` resolvido por `userId` batendo, devolve `404` não `403`**
  (`UserListServiceImpl.findOwnedList`) — mesmo padrão de `DiaryEntryServiceImpl.findOwnedEntry`,
  pra não revelar que a lista existe e pertence a outra pessoa.
- **`watchedPercentage` e `contentState` são resolvidos sob demanda no escopo do viewer** (2026-09-14,
  `UserListContentStateServiceImpl.resolve`/`ContentStateResolver`, substituindo a versão anterior que
  cruzava `UserListItem` com `DiaryEntry` via `EXISTS`) — `GET /users/{userId}/lists`
  passa o `viewerId`, não o dono indicado no path; `GET /lists/{listId}` também usa o viewer da sessão;
  em `POST /users/me/lists/bulk`, dono e viewer coincidem por definição. O serviço usa o histórico do
  viewer e suas preferências de região/idioma, sem expor o histórico do dono da lista. O denominador
  de `watchedPercentage` é todos os itens de `content` da lista, ignorando itens de lista aninhada.
  O numerador contém somente itens com `watchStatus = WATCHED`; `UNKNOWN` fica fora do numerador,
  mas continua no denominador. Lista sem item de `content` retorna `0.0`. Batch em
  `GET /users/{userId}/lists` (ver entrada `previewItems`/`nestedListsCount` abaixo) —
  `getWatchedPercentagesByListIds` resolve todos os itens de `content` da página numa leva.
- **`watchStatus` de SERIES/SEASON considera somente episódios regulares já lançados**
  (`ContentStateResolver`) — o denominador contém episódios com `airDate` hoje ou no passado, sem
  incluir episódios futuros. Se todos os episódios já lançados foram assistidos, o item é
  `WATCHED` mesmo quando a série ainda tem `productionStatus = IN_PROGRESS`; um novo lançamento
  aumenta o denominador e pode devolver o item para `PARTIALLY_WATCHED`. As contagens usam
  coordenadas distintas, então rewatches não aumentam o progresso, e a temporada 0 fica fora.
- **`releaseStatus` e `productionStatus` são dimensões independentes de `watchStatus`**
  (`ContentStateResolver`) — `releaseStatus` é `RELEASED`, `UPCOMING` ou `UNKNOWN`, comparando a
  data aplicável com o `Clock` do backend; `productionStatus` normaliza `Released`/`Ended` para
  `FINISHED`, `Canceled` para `CANCELLED`, `Returning Series`/`In Production`/`Post Production`
  para `IN_PROGRESS` e `Planned`/`Pilot`/`Rumored` para `PRE_RELEASE`. Para EPISODE,
  `productionStatus` é `null`, pois a disponibilidade do episódio é representada por
  `releaseStatus`.
- **Schedule incompleto não afirma progresso** (`UserListContentStateServiceImpl`/
  `ContentStateResolver`) — falha, ausência ou resposta incompleta do TMDB mantém o item na lista,
  devolve `watchStatus = UNKNOWN` para agregados e deixa os contadores nulos; o item não é removido
  nem tratado como não assistido por falta de informação.
- **Leitura de schedule compartilhada com o calendário** (`ContentScheduleReader`) — filmes, séries
  e temporadas são resolvidos por chave natural, com cache e deduplicação. O serviço de listas não
  chama `CalendarService`, não cria interesse de calendário e não faz uma chamada TMDB por item
  quando vários itens compartilham uma série ou temporada.
- **Sem constraint de unicidade em `name`** — um usuário pode ter duas listas com o mesmo nome; não
  documentado em `database-schema.html` nem sugerido pelo `openapi.yaml`, diferente de
  `Top5Entry`/`WatchlistEntry`/`DroppedEntry`, que têm `UNIQUE` explícito envolvendo conteúdo.
- **`previewItems`/`nestedListsCount` calculados por lista, não um placeholder** (`UserListServiceImpl.
  toResponseDto`, `UserListItemService.getPreviewItems`/`countNestedLists`, adicionados em 2026-08-19
  a pedido do usuário) — diferente de `watchedPercentage` acima, esses dois são computados de verdade
  a cada resposta. `previewItems` traz os até 5 primeiros itens de `Content` da lista, ordenados por
  `position`; `nestedListsCount` conta quantos itens são listas aninhadas. Como uma `UserList` trava
  como "de conteúdo" ou "de listas" a partir do primeiro item (nunca mistura), na prática só um dos
  dois campos é não-vazio por vez: uma lista-de-listas sempre reporta `previewItems: []` e
  `nestedListsCount` só mostra a quantidade, sem preview do conteúdo das listas aninhadas em si —
  decisão explícita do usuário, pra não precisar resolver visibilidade recursiva de cada lista
  aninhada só pra montar uma listagem. `POST /users/me/lists` (lista nova, sem itens) usa
  `List.of()`/`0` direto, sem consultar o repositório; `PATCH /lists/{listId}` sempre reconsulta os
  itens reais da lista (que pode já ter itens adicionados via `POST /lists/{listId}/items` antes do
  patch).
- **`GET /lists/discover` é um read-model autenticado de listas públicas, filtrado e ordenado no banco**
  (`UserListServiceImpl.getDiscoverLists` / `UserListRepository.findByVisibilityOrderByLikesCountDescCreatedAtDescIdDesc`)
  — a consulta filtra `PUBLIC` diretamente, usa o `likesCount` desnormalizado e aplica a ordenação fixa
  `likesCount DESC`, `createdAt DESC` e `id DESC` como desempates determinísticos. Listas `FOLLOWERS`
  e `PRIVATE` ficam excluídas mesmo quando o perfil do dono é público. A montagem da resposta reutiliza
  o enriquecimento em lote de `mapToResponseDtoPage` para o viewer autenticado.
- **`GET /users/{userId}/lists` batching de `previewItems`/`nestedListsCount`/`watchedPercentage`
  entre as listas da mesma página** (otimização feita em 2026-08-20, a pedido do usuário, que apontou
  o N+1 introduzido em 2026-08-19/2026-08-20 — antes, cada lista da página disparava suas próprias
  queries de preview/contagem/percentual, então uma página de N listas custava até `1 + 4N` queries).
  `UserListServiceImpl.getUserLists` agora extrai os ids de todas as listas da página e chama três
  métodos em lote — `UserListItemService.getPreviewItemsByListIds`/`countNestedListsByListIds`/
  `getWatchedPercentagesByListIds` (`Collection<UUID> -> Map<UUID, ...>`) — reduzindo o custo pra 4
  queries fixas por página, independente de quantas listas ela contém. Os métodos por-lista
  (`getPreviewItems`/`countNestedLists`/`getWatchedPercentage`, usados por `getUserListById`,
  `updateUserList` e `createUserListWithItems`, que sempre operam sobre uma única lista) passaram a
  delegar pros métodos em lote com uma coleção de um elemento, sem duplicar a lógica de query.
  `UserListItemRepository.findContentItemsByUserListIdInOrderByPosition` também ganhou `JOIN FETCH
  uli.content`, eliminando um N+1 secundário que já existia dentro do próprio preview (cada item
  batendo o proxy lazy de `Content` on-demand pra montar o `ContentRefDTO`). As antigas queries
  por-lista (`findTop5ByUserListIdAndContentIdIsNotNullOrderByPositionAsc`,
  `countByUserListIdAndChildListIdIsNotNull`, `countByUserListIdAndContentIdIsNotNull`,
  `countWatchedContentItems`) foram removidas do repositório, substituídas pelas versões em lote
  (`countNestedListsByUserListIdIn`, `countContentItemsByUserListIdIn`,
  `countWatchedContentItemsByUserListIdIn`, todas devolvendo `List<UserListCount>`, uma projection
  `userListId`/`count` agrupada por `GROUP BY`). **Desde 2026-09-14**, `getWatchedPercentagesByListIds`
  não usa mais `countWatchedContentItemsByUserListIdIn` (que ficou sem chamador) — carrega todos os itens
  de `content` da página via `findAllContentItemsByUserListIdInOrderByPosition` e delega pro
  `UserListContentStateServiceImpl.resolve`, que calcula `watchedPercentage` a partir de `contentState`
  (ver bullet acima) em vez de contar `DiaryEntry` diretamente.
- **`containsContent` só é resolvido quando `GET /users/{userId}/lists` recebe o parâmetro opcional
  `contentId`, `null` em qualquer outra resposta com `UserListResponseDTO`** (`UserListServiceImpl.
  getUserLists`/`mapToResponseDtoPage`, `UserListItemService.getListIdsContainingContent`,
  `UserListItemRepository.findUserListIdsContainingContent`) — pensado pra tela de "adicionar a uma
  lista" a partir da tela de um content, marcando as listas do usuário que já o contêm. Mesmo padrão
  de batching dos outros contadores acima: uma única query (`userListId IN :listIds AND content.id =
  :contentId`) resolve o conjunto de listas que contêm o content pra página inteira, e cada lista
  mapeia pra `true`/`false` conforme pertence a esse conjunto — nunca dispara quando `contentId` não é
  passado (`contentId != null` guarda a chamada em `mapToResponseDtoPage`). Um `contentId` que não
  existe simplesmente resolve `false` pra todas as listas, sem `404` — mesma filosofia de
  `GET /contents/{contentId}/stats`.
- **`UserListResponseDTO`/`UserListDetailedResponseDTO` não embutem o dono** — decisão tomada com o
  usuário em 2026-08-19: diferente de `UserListPreviewDTO` (usado só pra representar uma lista
  aninhada dentro de `UserListItem.childList`, que pode pertencer a qualquer usuário), toda rota que
  retorna `UserListResponseDTO`/`UserListDetailedResponseDTO` hoje já tem o dono implícito no
  contexto da chamada (`userId` no path de `GET /users/{userId}/lists`, ou o usuário autenticado em
  `POST /users/me/lists(/bulk)` e `PATCH /lists/{listId}`) — igual ao padrão já seguido por
  `Top5EntryResponseDTO`/`WatchlistEntryResponseDTO`/`DiaryEntryResponseDTO`/`DroppedEntryResponseDTO`,
  nenhum dos quais embute `user`. Quando a `Search` (Fase 8) precisar listar `UserList` de vários
  usuários diferentes, esse dado deve vir num DTO de resultado de busca próprio, não reaproveitando
  este.
- **`POST /users/me/lists/bulk` cria a lista e insere todos os itens na mesma transação: tudo ou
  nada** (`UserListServiceImpl.createUserListWithItems`) — delega a inserção inteira pra
  `UserListItemService.addItems` (ver regra abaixo), passando o array `items` de uma vez, na ordem em
  que vieram; se qualquer item falhar — por exemplo dois itens do próprio payload apontando pro mesmo
  `tmdbId`+`type`, o que dispara a mesma constraint única `uq_user_list_items_user_list_id_content_id`
  usada por um insert avulso — a exceção propaga e desfaz a criação da lista inteira junto com os
  itens já inseridos, não deixa uma lista parcialmente populada. Só aceita `content` por item
  (filme/série/temporada/episódio, sem restrição de `type` — mesma ausência de validação de tipo que
  `POST /lists/{listId}/items` já tinha); não é possível popular uma lista-de-listas por esse
  endpoint, só filmes/séries (e demais tipos de `Content`) diretamente — para itens de lista aninhada,
  usar `POST /lists/{listId}/items` depois de criar a lista.
- **`POST /lists/{listId}/items/bulk` insere vários itens numa lista já existente, tudo ou nada, num
  único round-trip de escrita pra toda a chamada** (`UserListItemServiceImpl.addItems`, reescrito em
  2026-08-24 — mesma implementação reaproveitada por `createUserListWithItems` acima) — `findOwnedList`
  e a checagem de travamento de tipo (`assertListIsNotLockedAsListOfLists`) rodam **uma vez** antes do
  loop, não por item; `countByUserListId` também roda uma única vez pra achar a posição inicial, e
  todas as entidades `UserListItem` são montadas em memória com posições incrementais pré-calculadas
  antes de qualquer escrita. A lista inteira é persistida com um único `saveAll(...)` + `flush()`, em
  vez de um `save`+`flush` por item — get-or-create de `Content` continua rodando por item (via
  `ContentServiceImpl.getOrCreateReference`), já que cada item pode referenciar um `tmdbId` distinto e
  isso é inevitável, mas deixou de disparar um `INSERT`+`flush` síncrono por item na tabela
  `user_list_items`. Qualquer falha (item de `content` inválido, duplicata dentro do próprio payload,
  item já presente na lista, ou a lista já travada como lista-de-listas) propaga e desfaz todos os
  itens da chamada, sem deixar a lista parcialmente populada — a mesma constraint única
  `uq_user_list_items_user_list_id_content_id` cobre tanto a duplicata intra-payload quanto a
  duplicata contra itens já existentes na lista, sem checagem dedicada; como não há mais um `flush`
  por item, uma duplicata intra-payload só se manifesta no `flush` final do lote inteiro, não no meio
  do loop — mesmo resultado observável (`409`, nada persistido), só muda quando o banco detecta o
  conflito. Como `addItems` não aceita `position` por item, todo item cai sempre na última posição
  livre a partir da posição inicial pré-calculada (mesmo comportamento de antes); para inserir em
  posição explícita, usar o endpoint avulso (`POST /lists/{listId}/items`). Só aceita `content` por
  item, igual a `POST /users/me/lists/bulk` — não é possível popular uma lista-de-listas por esse
  endpoint.
- **`itemsCount`/`commentsCount`/`totalRuntimeMinutes`** — três números novos em `UserList`/
  `UserListDetailed`. `itemsCount` (`UserListItemRepository.countAllItemsByUserListIdIn`, content +
  lista aninhada somados) e `totalRuntimeMinutes` (`sumRuntimeMinutesByUserListIdIn`, só itens de
  `content`, usa exclusivamente `totalRuntimeMinutes` persistido de `SERIES` e `runtimeMinutes` nos
  demais tipos) reaproveitam o mesmo padrão de batching em lote já usado por
  `previewItems`/`nestedListsCount`/`watchedPercentage` em `UserListServiceImpl.getUserLists`. A
  leitura do total de uma lista não chama `ContentDetailsServiceImpl`, `TmdbClient` nem endpoints de
  temporada: usa somente os campos já persistidos em `Content`; itens de lista aninhada ficam fora e
  conteúdo sem runtime aplicável contribui zero. `commentsCount` (`CommentRepository.countByListId`/
  `countByListIdIn`) é uma `COUNT` de verdade a cada request, não desnormalizado como `likesCount` —
  não compensa manter mais uma coluna sincronizada só pra isso. Em `GET /lists/{listId}` (detalhe),
  `itemsCount` não gera query própria — é só `items.size()`, já que a lista de itens inteira já foi
  carregada de qualquer forma.
- **`rank` (reordenação manual entre as listas do mesmo dono)** — coluna nullable
  (`V31__add-rank-to-user-lists.sql`), com `UNIQUE (user_id, rank)` (Postgres trata múltiplos `NULL`
  como distintos entre si, então listas ainda não rankeadas não colidem). Atribuída automaticamente
  como `N+1` (`N` = quantidade de listas já rankeadas do dono) em `createUserList`/
  `createUserListWithItems` — toda lista nova a partir de agora entra rankeada; listas anteriores à
  migration ficam com `rank = null` até serem movidas pela primeira vez. Reordenar é feito via
  `PATCH /lists/{listId}` com `rank` no corpo (`UserListServiceImpl.applyRankChange`), reaproveitando
  a mesma técnica de posição temporária + deslocamento em massa de `WatchlistEntry.moveEntry`
  (`parkRanksInRange`/`settleParkedRanks`), só que escopada por `userId` sozinho (rank é do dono, não
  por tipo). Uma lista com `rank = null` é **adotada** no fim da sequência (`N+1`) antes de aplicar o
  movimento pedido — só depois disso ela passa a competir por posição com as demais. `rank` maior que
  a quantidade de listas rankeadas é `400`; pedir o mesmo rank já atual é no-op; a escrita final usa
  `saveAndFlush` dentro de um `try/catch DataIntegrityViolationException` → `409`, mesmo padrão de
  corrida do `WatchlistEntry`.
- **Modo contínuo de reordenação usa lotes leves e revisão do dono** (`UserListOrderServiceImpl`,
  `UserListOrderSnapshotReader`, migration `V104`) — `GET /users/me/lists/order` busca até 30 linhas
  por cursor keyset `(rank,id)`, sem montar cards. A revisão em `users.user_list_order_revision`
  invalida cursores após insert/delete/mudança de rank; listas legadas sem rank recebem posição ao fim
  da coleção na V104, preservando `created_at DESC, id DESC`. `PATCH` exige essa revisão e aplica até
  100 movimentos únicos por `movedId` numa transação; âncoras repetidas são permitidas e revisão
  vencida retorna `409`.
- **Ordenação de `GET /users/{userId}/lists` por `sortBy`** — `rank`/`updatedAt`/`name`/`likesCount`
  são colunas reais de `UserList`, then reaproveitam o `Sort` genérico já suportado por
  `PageRequestFactory.build(pageNumber, pageSize, sortBy, sortDirection)` (nenhuma query nova).
  `itemsCount`/`commentsCount` **não** são colunas — pedir ordenação por eles cai em duas queries
  nativas próprias (`UserListRepository.findByUserIdOrderByItemsCount`/`...CommentsCount`, `LEFT JOIN`
  + `GROUP BY` + `COUNT`), já que o mecanismo de `Sort` do Spring Data não alcança uma coluna
  agregada. A direção (asc/desc) é resolvida via `CASE WHEN :sortDirection = 'ASC' THEN ... END ASC,
  CASE WHEN ... = 'DESC' THEN ... END DESC` na própria query nativa — necessário porque bind
  parameter não pode substituir a palavra-chave `ASC`/`DESC` diretamente em SQL. `sortBy` fora dessa
  lista de seis valores é `400` (`UserListServiceImpl.getUserLists`).
- **`sortDirection` fora de `asc`/`desc` (case-sensitive) é `400`, não silenciosamente tratado como
  `asc`** (`PageRequestFactory.build`, mais `UserListServiceImpl.assertValidSortDirection` chamado no
  início de `getUserLists`/`getUserListById` — adicionado 2026-09-06, item 1 de
  `docs/pending/erros-silenciosos-sem-400-2026-09-04.md`) — antes, `"desc".equals(sortDirection)` era a
  única checagem em todo lugar que usa `sortDirection` (`PageRequestFactory`, e os três pontos de
  `UserListServiceImpl` que decidem `ASC`/`DESC` pra query nativa ou pro comparator em memória);
  qualquer valor que não fosse exatamente a string `"desc"` minúscula — `"DESC"` (forma comum de
  cliente), `"descending"`, um typo — silenciosamente virava ascendente, dando a entender que o
  parâmetro foi aceito quando na verdade foi ignorado. `openapi.yaml` já documentava `sortDirection`
  como `enum: [asc, desc]`; a validação agora força esse contrato de verdade. `assertValidSortDirection`
  existe porque `PageRequestFactory.build` sozinho não cobre os dois ramos de `UserListServiceImpl` que
  nunca chegam a chamar o overload de 4 argumentos (`itemsCount`/`commentsCount` via query nativa, e o
  sort em memória de `filterAndSortItems`) — os dois herdariam o mesmo bug silenciosamente se só a
  fábrica fosse corrigida.
- **Filtro/ordenação de itens em `GET /lists/{listId}`** — aplicado inteiramente em memória sobre a
  lista de itens já carregada (`UserListServiceImpl.filterAndSortItems`), antes do recorte da página;
  a lista inteira é buscada para que filtros, ordenação e agregados sejam resolvidos sobre o conjunto
  completo. `type` filtra por `content.type`; `genre`
  filtra por `content.genres().contains(...)`; `sortBy` aceita `position` (default)/`dateAdded`
  (`createdAt` do item)/`duration` (`content.runtimeMinutes`, portanto a média persistida de `SERIES`,
  `0` quando ausente) — valor fora dessa
  lista é `400`. `itemsCount`/`totalRuntimeMinutes` da resposta continuam refletindo a lista **inteira**,
  não o resultado filtrado — são estatísticas do recurso, não da view atual. Ordenar por "alfabética"
  ou "data de lançamento" não é suportado — `Content` nunca guarda título nem data de lançamento
  (dados só existem no TMDB), então isso é sempre trabalho do cliente.
- **Paginação dos itens de `GET /lists/{listId}`** (`UserListServiceImpl.getUserListById`) — `page` e
  `size` são opcionais e usam semântica 1-based na API (`page` omitido = 1; `size` omitido = 20).
  `page < 1` e `size < 1` retornam `400`; `size` acima do teto é limitado. O `itemScope` (escopo
  completo da lista, resolvido sem os filtros nem o recorte da página) define o teto: `EPISODE` usa
  24 itens e todos os demais escopos usam 30. `type`/`genre` e `sortBy`/`sortDirection` são
  aplicados ao conjunto completo antes do recorte da página. `itemsPage`, `itemsSize`,
  `itemsTotalElements`, `itemsTotalPages` e `itemsHasNext` descrevem a página e o conjunto filtrado;
  `itemsCount`, `watchedPercentage`, `totalRuntimeMinutes`, `commentsCount` e `itemScope` continuam
  representando a lista completa, sem serem recalculados a partir da página atual.
- **`GET /users/me/liked-lists` é sempre auto-visão, sem checagem de visibilidade de terceiro**
  (`UserListServiceImpl.getLikedLists`) — diferente de `getUserLists` (que resolve perfil privado do
  dono + visibilidade por lista PUBLIC/FOLLOWERS/PRIVATE), aqui o viewer só pode estar pedindo as
  próprias curtidas (`userId` vem sempre do usuário autenticado, nunca de um path variable), então não
  há "outro usuário" cuja visibilidade precise ser resolvida. `LikeRepository.findLikedListsByUserId`
  devolve as `UserList` curtidas mais recentemente primeiro (`ORDER BY l.createdAt DESC` na própria
  `Like`, não na lista). Reaproveita o mesmo batching de preview/itemsCount/commentsCount/
  totalRuntimeMinutes/likedByMe de `getUserLists` via um método privado comum
  (`mapToResponseDtoPage`), extraído nesta mudança para não duplicar a lógica entre os dois métodos.

- **O progresso dedicado da lista usa somente o viewer autenticado** (`UserListServiceImpl.getUserListProgress`/
   `GET /lists/{listId}/progress`) — a posse da lista nunca substitui o usuário da sessão no histórico usado para
   calcular assistência. A mesma visibilidade de `GET /lists/{listId}` é aplicada antes de qualquer leitura.
- **Filmes e episódios não expõem estado individual na tela de progresso** (`UserListProgressResponseDTO`/
   `UserListProgressItemDTO`) — esses itens continuam presentes para renderização, mas o contrato só revela
   `totalItems`, `watchedItems` e `watchedPercentage`; o serviço consulta os IDs assistidos em uma única agregação
   e não chama o TMDB nesse caminho.
- **Séries e temporadas retornam todos os itens da lista, inclusive 0%, parciais e 100%**
   (`SeriesProgressReaderImpl`/`SeriesProgressAssembler`) — a contagem de episódios deduplica coordenadas,
   ignora rewatches e Specials, e reaproveita as mesmas regras de progresso da tela `Progress`.
- **A resposta de progresso da lista inclui apresentação de série e envelope de uma página**
  (`SeriesProgressReaderImpl`, `SeriesProgressAssembler`, `UserListServiceImpl.getUserListProgress`): cada
  série recebe título, pôster, último episódio assistido, próximo episódio e temporadas completas separadas
  em `completedSeasonProgress`. `backdropPath` vem da primeira série na ordem da lista. Os metadados
  `page`/`size`/`totalPages` descrevem a lista inteira, que continua sendo retornada sem recorte ou parâmetros
  de paginação. Um item SEASON ainda recebe o progresso da temporada mesmo quando ela está em
  `completedSeasonProgress` da série; falhas opcionais de apresentação TMDB deixam esses campos nulos.
- **Leitura de progresso de séries é deduplicada e cacheada** (`SeriesProgressReaderImpl`/
   `SeriesProgressMetadataRefreshService`) — uma lista com várias referências à mesma série usa um único lote
   de IDs e um único carregamento de snapshots; temporadas sem uma linha `Content` própria do tipo `SERIES`
   ainda usam o `seriesTmdbId` da referência da temporada.

## UserListItem

- **Remoção por conteúdo ou em lote** (`UserListItemServiceImpl.removeByContent`, `removeItems`) —
  exige posse da lista e retorna `204` ao repetir uma remoção. O lote ignora IDs fora da lista,
  preserva a ordem relativa e compacta as posições na mesma transação que marca os vínculos de
  importação como removidos.

- **Leitura raw e visual compartilha seleção de página** (`UserListItemPageReaderImpl`): filtros,
  resolução de escopo, autorização de notas do dono, ordenação e paginação são compartilhados por
  `GET /lists/{listId}` e `GET /lists/{listId}/view`. `RAW` preserva placeholders de listas filhas
  inacessíveis para manter o contrato legado; `VISUAL` os remove antes de filtrar e paginar. O modo
  é interno e não é parâmetro HTTP. `watchStatus` aceita `WATCHED`, `PARTIALLY_WATCHED`, `UNWATCHED`
  e `UNKNOWN`, filtra antes do enriquecimento de médias e não se aplica ao escopo `LIST` (400).
- **Temporada especial em listas** (`UserListContentStateServiceImpl`): a temporada 0 fica com
  estado de visualização desconhecido quando não há agenda regular aplicável. Um episódio
  especial conserva a evidência de visualização do evento no Diário.
- **Remoção simultânea do mesmo item** (`UserListItemServiceImpl.removeItem`): a existência do
  vínculo é verificada depois dos bloqueios. O primeiro DELETE retorna 204 e compacta as
  posições. O seguinte retorna 404. Ao remover um vínculo aninhado, a lista filha permanece.
- **Gênero herdado para temporadas e episódios** (`UserListItemPageReaderImpl`): gênero de itens
  `SEASON`/`EPISODE` vem da referência `Content` persistida de tipo `SERIES` com o mesmo
  `seriesTmdbId`; as referências pai são carregadas em lote. A filtragem não chama TMDB nem grava
  gênero nas referências de temporada/episódio.
- **Detalhe visual de lista** (`UserListDetailViewServiceImpl`): `GET /lists/{listId}/view` monta
  cards em lote somente para a página final e os previews selecionados de listas filhas. Cards
  `PARTIAL` e `UNAVAILABLE` preservam a linha. Cada item visual contém exatamente um card ou uma
  lista aninhada visível; previews aninhados têm limite de cinco cards e não expandem listas filhas
  recursivamente. A visibilidade da lista filha é verificada novamente durante a montagem para
  impedir exposição caso mude entre leitura e montagem. O endpoint não chama
  `GET /contents/details` por item. `backdropPath` no envelope usa o primeiro item de conteúdo da
  página: cards MOVIE/SERIES e EPISODE reutilizam o caminho já montado; SEASON inclui a série-pai na
  resolução para herdar o backdrop, reutilizando o cache TMDB compartilhado. Página vazia, primeiro
  item aninhado ou imagem ausente retorna null. Os cards selecionam `WATCHLIST_MEMBERSHIP` para
  retornar `viewerState.inWatchlist` do viewer autenticado, sem preencher as demais propriedades de
  `WATCHLIST_PROGRESS`; a resolução do estado já é compartilhada com `VIEWER_STATE`.
- **Progresso da lista por viewer** (`UserListServiceImpl.getUserListProgress`, com agregação em
  `aggregateSeriesProgress`): `movieProgress` conta
  somente filmes e usa IDs assistidos e runtimes locais do viewer autenticado; `seriesProgressAggregate`
  soma o progresso das séries incluídas. `remainingRuntimeMinutes` agregado é `null` se qualquer
  série incluída tiver runtime restante desconhecido. A lista de itens mantém sua ordem e não expõe
  estado individual para MOVIE/EPISODE. Listas cujo escopo é `LIST` são rejeitadas com 400.

- **Referência polimórfica entre `Content` e outra `UserList`, exatamente uma das duas** —
  `content_id`/`child_list_id` são ambos nullable, com `ck_user_list_items_target` garantindo que
  toda linha preenche exatamente um dos dois, nunca os dois nem nenhum. Decisão tomada com o usuário
  em 2026-08-18 (ver `development-stages.md` § Fase 4): uma `UserList` pode conter outra `UserList`
  como item ("lista de lista"), não só `Content` — mesmo espírito da referência polimórfica de
  `Comentario` (`Conteudo`/`Lista`/`Log`), só que com dois alvos aqui.
- **Sem auto-referência** (`ck_user_list_items_no_self_reference`) — `child_list_id` nunca pode ser
  igual ao `user_list_id` da própria linha, bloqueando o caso trivial de ciclo (uma lista se
  referenciando via um item seu).
- **Sem `score`/nota própria** — diferente de `DiaryEntry`, `UserListItem` não tem campo de nota; a
  avaliação de um conteúdo é sempre a de `DiaryEntry.score` (a nota "atual" de um usuário pra um
  conteúdo, não uma por lista). `description` (`VARCHAR(400)`) é a única anotação livre aceita num
  item, e vale tanto pra item de conteúdo quanto pra item de lista aninhada.
- **Profundidade máxima de um nível e trava de tipo, implementadas em `UserListItemServiceImpl.addItem`**
  (as duas regras de "lista de lista" que a migration não conseguia expressar num `CHECK` simples):
  `resolveChildList` rejeita (`400`) tanto (a) uma lista-pai que já está aninhada como item dentro de
  qualquer outra lista (`existsByChildListId(parentListId)`) quanto (b) um `childListId` cuja própria
  lista já contém outras listas como item (`existsByUserListIdAndChildListIdIsNotNull(childListId)`);
  `assertListIsNotLockedAsListOfLists`/`assertListIsNotLockedAsContentList` travam a lista-alvo como "de
  conteúdo" ou "de listas" a partir do seu primeiro item (`400` ao tentar inserir um item do tipo oposto
  ao já presente). Checagem (a) foi adicionada em 2026-08-24 depois de a checagem (b) sozinha se mostrar
  insuficiente contra profundidade ilimitada: encadear `X → A → B` (cada lista nova, sem filhos próprios
  ainda) passava por (b) em cada etapa, já que (b) só olha se o *filho* que está sendo aninhado já
  contém netos — nunca se o *pai* já é ele mesmo um filho em outra lista; sem (a), a checagem de "um
  nível" só bloqueava aninhar `B` de novo dentro de `B` (ou de algo que já contivesse `B`), não bloqueava
  aninhar um `B` novinho dentro de um `A` que já é filho de `X`. As duas checagens de profundidade,
  combinadas, também bloqueiam ciclos indiretos (`A` aninha `B`, depois `B` tenta aninhar `A`): pra `B`
  aninhar `A`, (b) rejeita porque `A` já é uma lista-de-listas (contém `B`), e agora (a) também rejeita
  porque `A` já está aninhado dentro de `X`/de qualquer lista-pai — duas barreiras independentes em vez
  de uma coincidência de uma única checagem.
- **Trava de grupo de tipo de conteúdo, no mesmo espírito da trava de conteúdo-vs-lista acima**
  (`UserListItemServiceImpl.assertContentTypeGroupMatches`/`resolveExistingContentScope`, adicionada em
  2026-08-31) — além de travar entre "conteúdo" e "lista aninhada", uma lista de conteúdo também trava
  entre três grupos fechados e sem sobreposição: `{MOVIE, SERIES}` juntos, `SEASON` sozinho, `EPISODE`
  sozinho (`UserListItemScope.forContentType`/`resolve`, única fonte de verdade reutilizada tanto por
  `UserListItemServiceImpl` quanto por `UserListServiceImpl`). O grupo é inferido do primeiro item de conteúdo, sem coluna nova —
  mesma técnica da trava de lista-de-listas. `addItems` (bulk) precisa rastrear esse grupo como um valor
  em memória, não só consultar o banco por item: como o método monta todos os `UserListItem` antes de um
  `saveAll` único, um conflito **entre dois itens do mesmo payload** nunca apareceria numa consulta ao
  banco (nenhum dos dois ainda está persistido). `getItemScope`/`getItemScopeByListIds`
  (`UserListItemService`) expõem o grupo atual como `itemScope` em `UserListResponseDTO`/
  `UserListDetailedResponseDTO`, pro front avisar antes de tentar inserir algo que violaria a trava.
  `UserListServiceImpl.getUserListById` resolve esse campo com uma consulta própria e não-filtrada
  (`getItemScope`), nunca a partir dos itens já retornados por `getItems` — esses passam por
  `toVisibilityScopedResponseDto`, que zera `childList` de itens aninhados que o viewer não pode ver;
  calcular o escopo a partir deles fazia uma lista-de-listas cujas listas filhas fossem todas privadas
  pro viewer reportar `itemScope: null` em vez de `LIST`, divergindo do valor correto que
  `GET /users/{userId}/lists` já retornava pra mesma lista (esse endpoint consulta a contagem de listas
  aninhadas direto no banco, sem esse filtro de visibilidade por item).
  Uma lista criada antes dessa regra que já misturava grupos (nunca existiu essa restrição antes) resolve
  para `MIXED` em vez de reportar um grupo qualquer arbitrário — e fica, na prática, travada contra
  qualquer novo item de conteúdo, já que nenhum tipo candidato jamais bate com um grupo já misto; não há
  migração retroativa para essas listas. `addItem`/`addItems` adquirem um lock pessimista na linha da
  `UserList` (`UserListRepository.findByIdForUpdate`, `PESSIMISTIC_WRITE`) antes de checar o grupo — sem
  isso, duas inserções concorrentes na mesma lista ainda vazia liam `resolveExistingContentScope` como
  `null` nas duas e ambas passavam pela checagem; a corrupção de dado nunca chegava a acontecer de fato,
  porque as duas sempre calculam a mesma próxima `position` e colidem em `uq_user_list_items_user_list_id_position`
  (uma das duas sempre falha com `409`), mas a que perdia recebia um `409` genérico de "posição já
  ocupada" em vez do `400` real de "grupo de tipo incompatível" — o lock corrige essa resposta enganosa
  e deixa de depender de um efeito colateral acidental de outra constraint pra manter o invariante.
  Verificado sob concorrência real com `CyclicBarrier`/`ExecutorService`
  (`UserListItemControllerIntegrationTest.shouldOnlyLetOneContentTypeGroupWinWhenTwoDifferentGroupsRaceOnTheSameEmptyList`).
- **`childListId` pode apontar para uma lista de outro usuário, desde que visível a quem está
  adicionando** (decisão tomada com o usuário em 2026-08-18, atualizada em 2026-08-19 para o modelo de
  três estados) — uso de curadoria: uma lista-de-listas pode agregar listas de terceiros ("minhas
  listas favoritas de outros perfis"), não só listas do próprio dono. `UserListItemServiceImpl.resolveChildList`
  chama o mesmo `assertListIsVisibleTo` usado por `UserListServiceImpl.getUserListById` (dono, ou
  `visibility = PUBLIC`, ou `visibility = FOLLOWERS` com o usuário seguindo o dono da lista referenciada
  com status aceito); caso contrário `403` ("This list is private"). Diferente do padrão `404` usado
  em `findOwnedList` (que existe pra não revelar que um recurso pertence a outra pessoa), aqui a lista
  referenciada não é o recurso sendo editado — ela só precisa ser *visível*, então `403` é a resposta
  correta (mesmo espírito de `WatchlistEntryServiceImpl.assertCanViewWatchlist`).
- **Apagar uma lista referenciada como item aninhado em outra lista fecha o buraco de posição na lista
  pai, em vez de depender do `ON DELETE CASCADE` silencioso do banco**
  (`UserListServiceImpl.deleteUserList` → `UserListItemServiceImpl.removeItemsReferencingChildList`,
  corrigido em 2026-08-24) — a FK `fk_user_list_items_child_list` (migration `V20`) é `ON DELETE
  CASCADE`: sem essa correção, apagar uma `UserList` que estava aninhada como `childList` em outra
  lista fazia o banco remover a linha correspondente na lista pai silenciosamente, sem passar pelo
  fluxo `parkPositionsInRange`/`settleParkedPositions`, deixando a lista pai com um buraco de posição
  (ex.: 1,2,4,5 em vez de 1,2,3,4) — o que depois podia gerar falsos "conflito de posição" em inserções
  futuras. Como `childListId` pode apontar pra lista de outro usuário (regra acima), a mesma lista pode
  em teoria estar referenciada em várias listas-pai de donos diferentes ao mesmo tempo; `deleteUserList`
  agora busca **todos** os `UserListItem` que referenciam a lista sendo apagada
  (`UserListItemRepository.findByChildListId`) e remove cada um pelo mesmo caminho de
  `removeItem`/`deleteAndCloseGap` (fechando o buraco na lista pai correspondente a cada um) antes de
  apagar a lista em si — sem checagem de dono nesse passo, já que é um efeito colateral interno de
  limpeza, não uma ação solicitada pelo dono da lista pai. **Nota:** o mesmo padrão de cascade silencioso
  existe em teoria em `watchlist_entries` via `fk_watchlist_entries_content ON DELETE CASCADE`
  (migration `V17`), mas nenhum caminho de código apaga um `Content` hoje — `Content` é imutável por
  design (ver seção Content) — então esse lado do problema é inatingível na prática, não corrigido aqui
  por não haver nada pra corrigir.
- **`position` continua opcional no `POST`, com shift dos itens seguintes** (`UserListItemServiceImpl.
  insertAtPosition`) — decisão tomada com o usuário: diferente de `WatchlistEntry`/`Top5Entry` (que
  sempre inserem no fim e reordenam só via endpoint separado), `UserListItem` aceita `position` já na
  criação; sem ele, insere na última posição (`currentCount + 1`, via `countByUserListId`, não mais
  carregando a lista inteira só pra saber o tamanho). Com `position` explícito maior que a próxima
  posição livre, `400`.
- **`PATCH /lists/{listId}/items/{itemId}` edita `position` e `description` de forma independente,
  ambos opcionais** (`UserListItemServiceImpl.updateItem`, adicionado em 2026-08-21) — enviar só
  `description` reescreve a anotação sem tocar na posição; enviar só `position` reordena sem tocar na
  descrição; os dois juntos aplicam ambos na mesma chamada. Se `position` for igual à posição atual,
  não desloca nada (mesmo comportamento de no-op de `WatchlistEntryServiceImpl.moveEntry`); se maior
  que o total de itens atuais da lista, `400` (não é possível "mover para o fim" além do que já existe
  — pra isso, remova e insira de novo). Preserva `id`/`createdAt` do item, ao contrário de remover e
  recriar. Reaproveita o mesmo algoritmo de deslocamento em duas queries em massa
  (`parkPositionsInRange`/`settleParkedPositions`) e a mesma técnica de posição temporária
  (`performMove`, espelhando `WatchlistEntryServiceImpl.performMove` — ver regra em WatchlistEntry
  para o porquê da "estacionada" em offset gigante) usados por `insertAtPosition`/`deleteAndCloseGap`;
  uma falha de concorrência no `save` durante o deslocamento vira `409` (`ConflictException`), não
  propaga a exceção do Postgres.
- **Modo de reordenação lê itens em páginas distintas da leitura visual normal**
  (`UserListOrderSnapshotReader`, `UserListOrderServiceImpl`) — `GET /lists/{listId}/items/order`
  busca no máximo 30 linhas por keyset `(position,id)` e lê revisão/lote num snapshot consistente;
  não chama `UserListItemPageReaderImpl.read()`, que materializa a lista inteira para filtros,
  ordenação e página normal. O snapshot fecha a transação antes de `ContentCardAssembler` resolver
  metadados/TMDB, para não manter conexão aberta durante essa espera.
- **Referência aninhada inacessível mantém posição sem expor metadados nem servir de alvo**
  (`UserListOrderSnapshotReader`, `UserListOrderServiceImpl.assertNestedTargetsVisible`,
  `assertNoInaccessibleNestedListBetween`) — a resposta
  omite título e imagem e define `movable=false`; cliente e servidor impedem mover a referência ou
  atravessar sua posição. Para posições contíguas, a API consulta em lote quais referências aninhadas
  são visíveis e verifica cada movimento sobre a ordem que resulta dos anteriores. Posições legadas com
  lacunas usam a consulta indexada de visibilidade por intervalo. A rota só é acessível pelo dono da
  lista; outra posse retorna `404`.
- **Salvamentos de ordem dos itens são versionados e atômicos**
  (`UserListOrderServiceImpl.reorderListItems`, migration `V104`) — `PATCH /lists/{listId}/items/order`
  exige revisão atual, aceita até 100 `movedId` únicos e valida item/âncora na mesma lista. O bloqueio
  do agregado e os deslocamentos existentes acontecem na mesma transação; qualquer alvo inválido
  reverte todos os movimentos. A revisão em `user_lists.item_order_revision` também avança em
  insert/delete/alteração de posição dos endpoints antigos, importações e cascatas, invalidando cursores
  anteriores.
- **Remoção de itens confirma a posse antes de bloquear a estrutura** (`UserListItemServiceImpl.removeItem`,
  `UserListItemRepository.findChildListIdForRemoval`): a busca pelo filho restringe o vínculo à lista
  do solicitante. A remoção de um vínculo aninhado usa o bloqueio compartilhado de estrutura e lê as
  posições bloqueadas uma vez por lista. A remoção de conteúdo bloqueia a própria lista pelo ID e dono.
- **Excluir uma lista fecha lacunas entre ranks posteriores** (`UserListServiceImpl.deleteUserList`):
  a exclusão dos itens próprios e a compactação acontecem em lote, na transação que também remove
  referências à lista em outros agregados. A ordem relativa dos ranks restantes é preservada.
- **`insertAtPosition`/`deleteAndCloseGap` deslocam posição via duas queries `UPDATE` em massa
  (`UserListItemRepository.parkPositionsInRange`/`settleParkedPositions`, escopadas por `userListId`),
  não num loop item a item** — mesma técnica de `WatchlistEntry` (ver nota lá para o porquê da
  "estacionada" em offset gigante antes do valor final), adotada aqui porque uma lista de usuário não
  tem teto de itens (diferente do Top5, capado em 5, onde a mesma técnica quebra contra um `CHECK` de
  teto — ver nota em Top5Entry): antes dessa mudança, remover ou inserir no meio de uma lista com N itens
  custava `O(N)` round-trips só pra fechar o buraco/abrir espaço; `addItems` (inserção em lote) chamava
  `addItem` uma vez por item e cada chamada recarregava a lista inteira, tornando um lote de N itens
  `O(N²)`. Com `countByUserListId` substituindo o carregamento completo e o deslocamento indo pra duas
  queries em massa, inserir/remover passou a ser `O(1)` round-trips (fora o insert/delete da própria
  linha), e `addItems` voltou a ser `O(N)` — mas ainda `O(N)` round-trips de escrita de verdade (um
  `save`+`flush` por item), não só `O(N)` chamadas de método. Batching de escrita de fato (`saveAll` +
  um único `flush`, ver regra acima) só veio em 2026-08-24; até lá, um lote de 20 itens ainda gerava
  ~80-100 round-trips bloqueantes numa única requisição HTTP (ownership redundante, get-or-create de
  content, `countByUserListId`, insert e flush, por item).
- **Sem posição duplicada nem item duplicado na mesma lista** — `uq_user_list_items_user_list_id_position`
  bloqueia dois itens com a mesma `position` na mesma lista; `uq_user_list_items_user_list_id_content_id`/
  `uq_user_list_items_user_list_id_child_list_id` bloqueiam o mesmo `Content`/`UserList` aparecendo
  duas vezes na mesma lista (a coluna oposta, sempre `NULL` na linha, não colide em `UNIQUE` no
  Postgres — mesma técnica já usada em `Top5Entry`/`WatchlistEntry` pra combinar unicidade com campo
  opcional).
- **`customPosterUrl` só é permitido em item de `content`, nunca em item de `childList`** —
  `validateExactlyOneTarget` rejeita (`400`) `customPosterUrl` informado junto com `childListId` na
  criação; `updateItem` rejeita (`400`) `customPosterUrl` informado contra um item cujo
  `getChildList() != null` no patch. Uma lista aninhada não tem poster próprio; para itens de conteúdo,
  o campo é validado pela política compartilhada `@TmdbPosterPath`/`TmdbPosterPathValidator` e atualiza a
  tabela canônica `user_content_posters`, não uma coluna de `UserListItem`.
- **`sortBy=episodeAvgRating` em `GET /lists/{listId}` ordena pela nota média de episódios só do
  dono da lista, nunca do viewer** (`UserListServiceImpl.computeEpisodeAverageRatings`, adicionado
  em 2026-08-29) — `UserListItem` não tem nota própria (ver regra acima), então esse valor não é uma
  coluna, é calculado em memória a partir de `DiaryEntry.score` do dono: pra item `SERIES`, média de
  todo `DiaryEntry` tipo `EPISODE` do dono com `seriesTmdbId` igual ao `tmdbId` da série; pra item
  `SEASON`, mesma coisa restrita ao `seasonNumber`; pra item `EPISODE`, média das notas do dono pra
  aquele episódio exato (cobre rewatch com notas diferentes). Item `MOVIE` e item de lista aninhada
  nunca têm esse valor (não fazem sentido pro conceito de "episódio"). Uma única query
  (`DiaryEntryRepository.findScoredEpisodeEntriesByUserIdAndSeriesTmdbIdIn`, filtrando `score IS NOT
  NULL`) busca todos os `DiaryEntry` de episódio relevantes de uma vez, agrupados em Java por série/
  temporada/episódio, em vez de uma query por item. Item sem nenhuma nota do dono sempre ordena por
  último, em `asc` e em `desc` — não é um "nulls first" que a mera inversão do comparator geraria;
  a direção (`asc`/`desc`) só se aplica entre os itens que têm nota.
- **`globalEpisodeAvgRating` e `contentAvgRating` em `GET /lists/{listId}`** (`UserListServiceImpl`) —
  o primeiro ordena e expõe `globalEpisodeAverageRating`, a média de `DiaryEntry.score` de episódios
  dados por usuários com perfil público, agregada por série (item SERIES), temporada (item SEASON) ou
  episódio (item EPISODE); MOVIE e listas aninhadas retornam null. O segundo ordena e expõe
  `contentAverageRating`, média de notas dadas diretamente ao mesmo `Content` por usuários com perfil
  público, aplicável a MOVIE, SERIES, SEASON e EPISODE; listas aninhadas retornam null. A resposta
  também inclui `episodeAverageRating`, média dos episódios dada pelo dono da lista quando o viewer
  pode ver as notas do perfil dele. Um perfil privado não se torna visível por a lista ser PUBLIC:
  viewer sem acesso às notas recebe `episodeAverageRating: null`, e `sortBy=episodeAvgRating` retorna
  403. As duas médias públicas continuam disponíveis se a própria lista estiver visível. As três
  médias são carregadas em lote e itens sem valor ficam por último em `asc` e `desc`.

## Comment

- **Conjunto vigente de alvos**: cada comentário usa exatamente um entre `Content`, `UserList`, `DiaryEntry`, `DroppedEntry`, `Pick` e `PicksTemplate`; o alvo é escolhido pelo path, nunca pelo corpo da requisição.
- **`DroppedEntry` agora é o quarto alvo social local de comentários** (`CommentServiceImpl`/`CommentRepository`) — `GET/POST /dropped/{droppedEntryId}/comments` aplica a mesma visibilidade de perfil usada no diário, e `parentCommentId` precisa pertencer ao mesmo dropped.
- **Referência polimórfica entre `Content`, `UserList` e `DiaryEntry`, exatamente um dos três**
  (`ck_comments_target`, migration `V23`) — mesmo espírito da referência polimórfica de
  `UserListItem` (`Content`/`UserList` aninhada), só que com três alvos aqui em vez de dois. Cada um
  dos três métodos de criação (`createCommentOnContent`/`createCommentOnList`/
  `createCommentOnDiaryEntry`, `CommentServiceImpl`) resolve o alvo pelo path do endpoint chamado, não
  por um campo no corpo — o cliente nunca escolhe o alvo via payload.
- **`parentCommentId` é independente do alvo, mas precisa apontar pra um comentário do mesmo alvo**
  (`resolveParentCommentOnContent`/`resolveParentCommentOnList`/`resolveParentCommentOnDiaryEntry`) —
  validado em nível de aplicação (não expressável como `CHECK` simples): `404` ("Parent comment not
  found") se o `parentCommentId` não existe; `400` ("Parent comment must target the same
  content/list/diary entry") se existe mas aponta pra um alvo diferente do informado na própria
  chamada. Sem limite de profundidade de resposta (diferente de `UserListItem`, que trava lista-de-
  listas em um nível) — uma resposta pode responder a outra resposta indefinidamente.
- **Comentários e likes diretos em `UserList` seguem a visibilidade da lista, sem distinção pelo tipo de
  itens** (`CommentServiceImpl`/`LikeServiceImpl`) — qualquer lista visível, inclusive uma lista travada
  como lista-de-listas, pode receber comentários e likes. Dono, `PUBLIC`, `FOLLOWERS` com status aceito e
  `PRIVATE` continuam seguindo a mesma regra de acesso de `GET /lists/{listId}`. Replies continuam
  exigindo `parentCommentId` do mesmo alvo; likes continuam idempotentes, inclusive `unlikeList` quando não
  existe uma curtida prévia. As notificações sociais e os contadores (`commentsCount`/`likesCount`) mantêm
  o comportamento existente.
- **Visibilidade de `UserList` reaproveitada de `UserListServiceImpl`/`UserListItemServiceImpl`, mas
  duplicada em vez de compartilhada** (`CommentServiceImpl.assertListIsVisibleTo`) — mesma decisão de
  design já tomada nesses dois services (o método não é exposto pela interface `UserListService`), então
  `Comment` implementa sua própria cópia em vez de introduzir uma dependência nova entre packages.
  Aplicada tanto no `GET` quanto no `POST` de comentários de lista: dono sempre vê/comenta; `PUBLIC`
  libera qualquer autenticado; `FOLLOWERS` exige seguir o dono com status aceito; `PRIVATE` só o dono.
  `403` ("This list is private") caso contrário — igual ao padrão usado por `GET /lists/{listId}`.
- **Visibilidade de `DiaryEntry` decidida na implementação de `Comment` — regra de visibilidade padrão
  aplicada por linha, não só por listagem** (`CommentServiceImpl.assertDiaryEntryIsVisibleTo`) —
  decisão nova: até `Comment`, a única checagem de visibilidade de `DiaryEntry` existente era
  `DiaryEntryServiceImpl.assertCanViewDiary`, usada exclusivamente pela listagem `GET /users/{id}/diary`
  (perfil do dono público, ou viewer é o dono, ou viewer segue o dono com status aceito). Não havia
  nenhum endpoint que buscasse um `DiaryEntry` individual por id fora do próprio dono (`PATCH`/`DELETE`
  já são só-dono via `findOwnedEntry`). Como `GET/POST /diary/{diaryEntryId}/comments` agora permite
  que qualquer usuário autenticado referencie o registro de outra pessoa diretamente pelo id, a mesma
  regra de visibilidade padrão (repetida em `Follower`/`FollowedPerson`/`Top5Entry`/`WatchlistEntry`/
  `DroppedEntry`/`DiaryEntry`/`UserList`) foi replicada aqui pra não abrir uma forma nova de acessar/
  comentar o diário de um perfil privado sem seguir o dono. `403` ("This diary entry is private") caso
  contrário.
- **`DiaryEntryRepository.findByIdWithUser`, novo `@Query` com `JOIN FETCH d.user`** — usado só por
  `CommentServiceImpl` (listagem e criação de comentário em `DiaryEntry`), evita que
  `assertDiaryEntryIsVisibleTo` dispare uma query lazy adicional só pra ler `isProfilePublic` do dono;
  diferente da checagem de visibilidade de `UserList`, que nunca precisa carregar o `User` completo
  (a visibilidade é uma propriedade da própria lista, não do perfil do dono).
- **`containsSpoiler` default `false` quando omitido, resolvido no service via builder** — mesmo padrão
  documentado em `UserList.visibility`/`CLAUDE.md` (entidade com FK de alvo/dono, então a construção é
  toda no service, sem `@AfterMapping` no `CommentMapper`).
- **`DELETE /comments/{commentId}` só remove comentário próprio, dono resolvido por `userId` batendo —
  404, não 403** (`CommentServiceImpl.findOwnedComment`) — mesmo padrão de `findOwnedEntry`/
  `findOwnedList`, pra não revelar que o comentário existe e pertence a outra pessoa. A subárvore de
  respostas é apagada em cascata pelo banco (`fk_comments_parent_comment ... ON DELETE CASCADE`), sem
  lógica adicional no service.

## Like

- **`DroppedEntry` é alvo direto de Like** (`LikeServiceImpl.likeDroppedEntry`/`unlikeDroppedEntry`) com a mesma idempotência, visibilidade de perfil e manutenção de contador usadas no diário; `Like` continua exigindo exatamente um alvo por linha.
- **Curtir é idempotente, não um `ConflictException`** (`LikeServiceImpl.likeComment`/`likeDiaryEntry`) —
  mesma decisão já usada em `FollowedPersonServiceImpl.followPerson`: curtir algo já curtido pelo mesmo
  usuário simplesmente não faz nada (checagem `existsByUserIdAndCommentId`/`existsByUserIdAndDiaryEntryId`
  antes de tentar salvar), em vez de devolver erro. Segue o mesmo padrão de get-or-create idempotente
  contra corrida documentado em `CLAUDE.md`: a tentativa de `saveAndFlush` roda dentro de
  `NewTransactionExecutor.runInNewTransaction` (transação própria via `REQUIRES_NEW`), e a entidade
  `Like` é construída inteira dentro do mesmo lambda (proxies de `User`/`Comment`/`DiaryEntry` via
  `getReferenceById` nunca atravessam duas transações); se o `saveAndFlush` falhar com
  `DataIntegrityViolationException`, o método reconsulta a existência da linha — some se outra chamada
  concorrente venceu a corrida, propaga a exceção original só se a linha continuar realmente ausente.
- **Descurtir (`unlikeComment`) é idempotente, sem checar se o comentário alvo existe** — mesmo espírito
  de `FollowedPersonServiceImpl.unfollowPerson`: nenhuma `NotFoundException` se não havia curtida pra
  remover. Implementado como um `DELETE` em massa (`LikeRepository.deleteByUserIdAndCommentId`, ver
  regra de corrida abaixo), não mais um `find` seguido de `delete` de entidade.
- **Sem `LikeResponseDTO`/`LikeMapper`** — decisão consultada com o usuário: todos os endpoints de
  `Likes` no `openapi.yaml` (`POST`/`DELETE` em `/comments/{commentId}/like`, `/diary/{diaryEntryId}/like`
  e `/lists/{listId}/like`) respondem `204` sem corpo, então não existe nenhuma superfície que
  precisaria de um DTO de resposta — mesma situação (e mesma escolha) já aplicada a `Follower`/
  `FollowedPerson`, que também não têm mapper/DTOs.
- **Visibilidade de alvo reaproveitada de `CommentServiceImpl`, duplicada em vez de compartilhada**
  (`LikeServiceImpl.assertCommentIsVisibleTo`/`assertListIsVisibleTo`/`assertDiaryEntryIsVisibleTo`) —
  mesma decisão de design já tomada em `Comment`/`UserList`/`UserListItem` (métodos não expostos pelas
  interfaces de service, cada consumidor tem sua própria cópia): curtir um comentário cujo alvo é
  `Content` é sempre permitido (conteúdo não tem dono); se o alvo é `UserList`, aplica a mesma regra de
  `PUBLIC`/`FOLLOWERS`/`PRIVATE` já usada em `Comment`; se o alvo é `DiaryEntry` (direto, via
  `likeDiaryEntry`, ou indireto, via um comentário que responde a um registro de diário), aplica a mesma
  regra padrão de perfil público/dono/segue-aceito. `403` nos dois casos ("This list is private"/"This
  diary entry is private") — a checagem só roda enquanto a curtida ainda não existe; uma curtida já
  registrada nunca é revogada por uma mudança de visibilidade posterior.
- **`CommentRepository.findByIdWithTargets`, novo `@Query` com `LEFT JOIN FETCH` em `list`/`list.user`/
  `diaryEntry`/`diaryEntry.user`** — usado só por `LikeServiceImpl.likeComment`, evita
  `LazyInitializationException` ao ler o dono do alvo fora de uma transação aberta explicitamente
  (diferente de `CommentServiceImpl`, que roda a própria checagem dentro de um método `@Transactional`).
- **Gap do `openapi.yaml` resolvido na implementação do `Controller`**: `POST /diary/{diaryEntryId}/like`
  não tinha `DELETE` correspondente documentado (assimetria com o par `POST`/`DELETE` de
  `/comments/{commentId}/like`, sinalizada quando o `Service` foi implementado). Consultado com o
  usuário ao implementar `LikeController`: adicionado `DELETE /diary/{diaryEntryId}/like` ao
  `openapi.yaml`, e `LikeService.unlikeDiaryEntry` (mesmo padrão idempotente de `unlikeComment`/
  `unfollowPerson`) — os quatro endpoints de `Likes` agora são todos simétricos (curtir/descurtir nos
  dois alvos).
- **`LikeController` sem `RequestThrottler`** — mesma escolha já feita para `Comment`/`UserList`/
  `UserListItem` (domínios mais recentes sem rate limit dedicado), diferente de `Diary`/`Dropped`/
  `Follow*`/`Content`.
- **`likesCount` desnormalizado em `Comment`/`DiaryEntry`/`UserList` (Nível 1), mantido via `UPDATE` em
  massa, não uma `COUNT(*)` por requisição** — coluna `likes_count` (migration
  `V26__add-likes-count-to-likeable-tables.sql`, `NOT NULL DEFAULT 0`, backfill via subquery contra
  `likes` na própria migration) espelhada como `Integer likesCount` (`@Builder.Default = 0`) nas três
  entidades. `LikeServiceImpl.likeComment`/`likeDiaryEntry`/`likeList` incrementam via
  `CommentRepository`/`DiaryEntryRepository`/`UserListRepository.incrementLikesCount` (`@Modifying
  @Query("UPDATE ... SET likesCount = likesCount + 1 WHERE id = :id")`) dentro do mesmo
  `NewTransactionExecutor.runInNewTransaction` que já envolve o `saveAndFlush` do `Like` — mesma
  transação física, então uma reversão da curtida (corrida detectada via
  `DataIntegrityViolationException`) nunca incrementa sem o `Like` correspondente existir. `unlikeComment`/
  `unlikeDiaryEntry`/`unlikeList` ganharam `@Transactional` (antes rodavam sem transação própria) e chamam
  o `decrementLikesCount` correspondente (`WHERE ... AND likesCount > 0`, piso defensivo contra ficar
  negativo) só quando o `DELETE` em massa correspondente afetou pelo menos uma linha (ver regra de corrida
  logo abaixo) — descurtir um alvo sem curtida prévia não decrementa nada, mesmo padrão de idempotência de
  `unlikeComment` já documentado acima. Mesma técnica de `UPDATE` em massa já usada por
  `UserListItemRepository.parkPositionsInRange`/`settleParkedPositions`, só que aqui como
  incremento/decremento pontual por id, não reposicionamento em faixa.
- **Armadilha real encontrada e corrigida (já superada pela correção de corrida abaixo): `@Modifying(clearAutomatically = true)`
  nas seis queries de incremento/decremento apagava silenciosamente a curtida removida em
  `unlikeComment`/`unlikeDiaryEntry`/`unlikeList`** — na implementação original (find-then-delete: buscar
  o `Like`, chamar `likeRepository.delete(like)` na entidade, depois rodar o `UPDATE` em massa de
  decremento), `entityManager.clear()` (disparado pelo `clearAutomatically`, depois do `executeUpdate` do
  decremento) descartava qualquer alteração ainda não sincronizada com o banco na sessão corrente; como o
  `delete(like)` não tinha nenhum `flush()` explícito antes do `decrementLikesCount`, e o `UPDATE` em massa
  não pertence à mesma tabela de `likes` (Hibernate só auto-sincroniza entidades cuja tabela se sobrepõe à
  da query, então não sincroniza a remoção pendente por conta própria), a remoção do `Like` era descartada
  da sessão antes de chegar ao banco — o `DELETE` nunca era executado, mesmo a requisição HTTP devolvendo
  `204`. Pego pelo `LikeControllerIntegrationTest` existente (não alterado naquela sessão), que falhou nas
  três variantes de `unlike*` mesmo sem nenhuma mudança nele. Corrigido removendo `clearAutomatically = true`
  das seis queries (`@Modifying` puro). **Nota histórica:** essa armadilha inteira deixou de se aplicar a
  `unlikeComment`/`unlikeDiaryEntry`/`unlikeList` em 2026-08-24, quando o `find`+`delete` de entidade foi
  substituído por um `DELETE` em massa (ver regra de corrida abaixo) — sem entidade `Like` carregada na
  sessão, não há nada pro `clear()` descartar nesse caminho. A remoção do `clearAutomatically` nas queries
  de incremento/decremento continua valendo por consistência (nenhum consumidor futuro deveria depender de
  um `clear()` automático aqui), mas o cenário original do bug (delete de entidade seguido de `UPDATE` em
  massa sem flush) não existe mais nesses três métodos especificamente.
- **Corrida corrigida: `unlike*` concorrente podia decrementar `likesCount` duas vezes** (corrigido em
  2026-08-24) — a implementação original fazia `findByUserIdAndCommentId(...).ifPresent(like -> { delete;
  decrementLikesCount; })`: duas chamadas concorrentes de unlike pro mesmo par usuário+alvo podiam passar
  pelo `SELECT` antes de qualquer uma comitar o `DELETE`; quando a primeira comitava, o `DELETE` da segunda
  afetava `0` linhas, mas o `decrementLikesCount` rodava incondicionalmente mesmo assim, já que nada
  checava quantas linhas foram de fato apagadas — `Like` não tem `@Version`, então não havia exceção de
  lock otimista pra pegar essa corrida também. Efeito líquido: o contador ia silenciosamente ficando abaixo
  da contagem real com o tempo. Corrigido trocando o `find`+`delete` de entidade por um `DELETE` em massa
  que devolve quantas linhas afetou (`LikeRepository.deleteByUserIdAndCommentId`/
  `deleteByUserIdAndDiaryEntryId`/`deleteByUserIdAndListId`, `@Modifying @Query("DELETE FROM Like l
  WHERE ...")`, retorno `int`), e só chamando `decrementLikesCount` quando esse retorno é maior que zero.
  Isso é seguro contra a corrida porque o próprio `DELETE` já serializa o acesso à linha no Postgres: a
  segunda chamada concorrente bloqueia no lock de linha do `DELETE` até a primeira comitar, e ao ser
  liberada reavalia o `WHERE` e não encontra mais nada pra apagar (retorna `0`) — só uma das duas chamadas
  concorrentes de fato decrementa, não importa a ordem de chegada. As antigas `findByUserIdAndCommentId`/
  `findByUserIdAndDiaryEntryId`/`findByUserIdAndListId` (`Optional<Like>`) foram removidas do
  `LikeRepository` por ficarem sem uso — os testes que dependiam delas passaram a usar
  `existsByUserIdAndCommentId`/etc. (já existentes) pra verificar estado no banco.
- **Estado "curtido por mim" (`likedByMe`) resolvido em lote, não denormalizado nem checado por item** —
  três novas queries indexadas em `LikeRepository` (`findLikedCommentIds`/`findLikedDiaryEntryIds`/
  `findLikedListIds`, `SELECT alvo.id FROM Like WHERE user.id = :userId AND alvo.id IN :ids`), cobertas
  pelos mesmos índices únicos `uq_likes_user_id_comment_id`/`uq_likes_user_id_diary_entry_id`/
  `uq_likes_user_id_list_id` já existentes (o Postgres cria automaticamente o índice de suporte da
  `UNIQUE` composta, com `user_id` como coluna líder — casa exatamente com o predicado `user_id = ? AND
  alvo_id IN (...)`), sem precisar de índice novo. `LikeService.getLikedCommentIds`/
  `getLikedDiaryEntryIds`/`getLikedListIds` retornam `Set<UUID>` (vazio sem tocar o banco quando a
  coleção de ids de entrada já está vazia, mesmo guard-clause de
  `UserListItemServiceImpl.getPreviewItemsByListIds`/`countNestedListsByListIds`). `CommentServiceImpl`
  (as três variantes de `getCommentsFor*`, incluindo `getCommentsForContent`, que ganhou um parâmetro
  `viewerId` que não existia — `Content` não tem dono, mas curtir ainda é por usuário autenticado),
  `DiaryEntryServiceImpl.getDiaryEntries` e `UserListServiceImpl.getUserLists` buscam a página normalmente
  e então resolvem os ids curtidos da página inteira numa única query batched, evitando o N+1 de uma
  checagem de existência por item. Endpoints de criação (`createCommentOn*`, `createDiaryEntry`,
  `createDiaryEntriesInBulk`, `createUserList`, `createUserListWithItems`) passam `likedByMe = false`
  como literal, sem consultar `LikeRepository` — impossível ter curtido algo que acabou de ser criado na
  mesma chamada. Endpoints que retornam um recurso já existente e não paginado
  (`UserListServiceImpl.getUserListById`/`updateUserList`, `DiaryEntryServiceImpl.updateDiaryEntry`)
  reaproveitam o mesmo método batched do `LikeService` com uma coleção de um único id, em vez de um método
  dedicado a "checar um só" — evita duplicar a leitura em `LikeRepository`.

## Search

- **Busca é uma agregação de leitura, sem persistência própria** (`SearchController`/
  `SearchServiceImpl`) — o resultado combina conteúdos e pessoas obtidos ao vivo do TMDB com listas e
  usuários e templates de Picks locais; nenhuma entidade, migration ou metadata de filme/série é criada
  para armazenar a resposta.
- **O termo é validado na borda HTTP e normalizado antes da orquestração** (`SearchRequestDTO`/
  `SearchController`) — `q` não pode ser vazio, tem no máximo 100 caracteres e precisa ter pelo menos
  três caracteres depois do `trim`; `page` é 1-based e `size` aceita de 1 a 20. O serviço recebe o
  termo já aparado e não duplica a regra de tamanho.
- **O limite de página do TMDB é aplicado somente às buscas externas** (`SearchController`) — quando
  `type` é omitido ou vale `MOVIE`, `SERIES` ou `PERSON`, `page` deve ficar entre 1 e 500 e um valor
  acima de 500 retorna `400`; buscas locais `LIST`, `USER` e `PICKS_TEMPLATE` não têm esse limite externo.
- **A visibilidade de listas permanece encapsulada no repositório**
  (`UserListRepository.findVisibleByNameContainingIgnoreCase`) — o dono sempre vê suas próprias listas,
  qualquer usuário autenticado vê listas `PUBLIC`, listas `FOLLOWERS` aparecem apenas para quem segue o
  dono com status `ACCEPTED`, e listas `PRIVATE` de terceiros não aparecem. `SearchServiceImpl` passa o
  `viewerId` adiante e não duplica essa regra injetando `FollowerRepository`.
- **Templates de Picks são uma fonte local explícita do Search** (`SearchServiceImpl`/
  `PicksTemplateServiceImpl.listTemplates`/`PicksTemplatePreviewAssembler`) — `type=PICKS_TEMPLATE`
  busca templates pelo nome e retorna somente `PicksTemplatePreview`, nunca Picks preenchidos. A busca
  reutiliza o serviço de templates e a montagem de preview existentes, não chama `TmdbClient`, e respeita
  o limite fixo de 20 itens por array; `size` continua ignorado. Quando `type` é omitido, o agregado
  padrão permanece sem `templates`.
- **As fontes mantêm arrays independentes** (`SearchResultDTO`/
  `SearchServiceImpl`) — `contents` mistura filmes e séries preservando a ordem relativa recebida do
  TMDB, `people` fica separado, e as páginas locais de `lists` e `users` não inventam um total global
  para fontes que têm contagens próprias.
- **Imagens vindas do TMDB no Search são paths crus, sem host nem tamanho**
  (`TmdbImagePathBuilder`/`SearchServiceImpl`) — `posterUrl` e `photo` preservam o `file_path` do
  TMDB, como `/arquivo.jpg`, e permanecem `null` quando o respectivo path não existe. O cliente
  monta a URL final com o host e tamanho de imagem que preferir.
- **Busca local não depende do TMDB; busca externa falha de forma explícita**
  (`SearchServiceImpl`/`GlobalExceptionHandler`) — indisponibilidade do TMDB vira
  `TmdbUnavailableException` e `502 Bad Gateway`, sem resposta parcial nem reaproveitamento de cache
  vencido.
- **O viewer vem exclusivamente da sessão autenticada** (`SearchController`) — o endpoint não aceita
  um identificador de usuário no request; o UUID resolvido do principal é usado para escopar a consulta
  de listas visíveis.

- **A busca local de listas usa página fixa de 10 resultados** (`SearchServiceImpl.search`) — a regra vale
  para `type=LIST` e para o array `lists` da busca agregada sem tipo; o `size` recebido não altera esse
  tamanho, enquanto a página solicitada e as regras de visibilidade permanecem iguais.
- **O read model visual tem quatro escopos e paginação própria** (`SearchController`/
  `SearchViewServiceImpl`) — `GET /search/view` aceita somente `CONTENT`, `MOVIE`, `SERIES` e `PERSON`.
  `q` é aparado antes da validação e precisa ter entre 3 e 100 caracteres; `page` é 1-based, assume 1
  quando omitida e aceita de 1 a 500; `size` assume 18 quando omitido e aceita de 1 a 20. O envelope
  sempre retorna `scope`, `query`, `page`, `size`, `totalPages`, `totalResults`, `hasNext`, `contents` e
  `people`; o escopo `PERSON` preenche pessoas, os demais preenchem conteúdos. Quando o total externo
  exigiria mais de 500 páginas, `totalResults` permanece exato, mas `totalPages` e `hasNext` são limitados
  à última página acessível, a 500.
- **`CONTENT` combina fontes sem perder a posição lógica** (`ContentSearchPagePlanner`/
  `SearchViewServiceImpl`) — o total é a soma dos `total_results` de filmes e séries no TMDB, e `page`/
  `size` indexam uma única sequência global: rank 0 de filme, rank 0 de série, rank 1 de filme, rank 1 de
  série e assim por diante até uma fonte acabar; os ranks restantes da fonte mais longa vêm depois.
  `totalPages` e `hasNext` são calculados sobre esse total combinado e o `size` pedido, com teto de 500
  páginas. A janela de cada fonte é planejada a partir desses slots. Um slot sem resultado materializado
  é omitido da resposta sem promover o rank posterior, embora o total externo permaneça o mesmo.
- **As páginas visuais respeitam o tamanho pedido sobre a página fixa do TMDB** (`TmdbSearchWindowReader`)
  — o serviço lê as páginas externas necessárias para montar o intervalo visual solicitado, calcula os
  metadados a partir do total externo e preserva a ordem de origem. Isso vale para os escopos diretos e
  para cada fonte do escopo misto, sem tratar filme e série como duas paginações independentes.
- **A regiao preferida e aplicada conforme o contrato de cada endpoint TMDB** (`SearchViewServiceImpl`/
  `TmdbClient`) — buscas de filmes recebem `preferredRegion`, cuja regiao tambem participa da chave de
  cache; os endpoints de series e pessoas nao oferecem esse parametro. O enriquecimento visual dos cards
  continua usando idioma e regiao preferidos.
- **Cards visuais reutilizam enriquecimento em lote e têm fallback** (`SearchContentViewAssembler`/
  `ContentCardAssembler`) — o card pede metadata básica, estado do viewer e progresso de watchlist. Se a
  metadata adicional do TMDB falhar ou vier incompleta, o item não desaparece: título, poster e ano vindos
  da busca continuam sendo usados quando disponíveis, e `previewStatus` distingue `AVAILABLE`, `PARTIAL`
  e `UNAVAILABLE`. O `voteAverage` permanece o valor da resposta de busca do TMDB; nunca é convertido em
  média ou estatística comunitária do Watchwise.
- **A leitura visual não cria referências de conteúdo** (`SearchViewServiceImpl`/
  `SearchContentViewAssembler`) — a composição consulta coordenadas TMDB e estado existente do viewer,
  mas não chama `ContentService.getOrCreateReference`, não persiste `Content` nem metadata de filme ou
  série, e não transforma uma leitura em ação de escrita.

## Calendar

- **Calendário usa snapshots compartilhados, não referências `Content`** (`CalendarServiceImpl`,
  `CalendarScheduleSnapshotStore`): a identidade inclui conteúdo, região e idioma; a leitura serve
  snapshots frescos, pode hidratar/refrescar os ausentes e preserva um snapshot utilizável quando uma
  atualização transitória falha. `CalendarServiceImpl` não chama `ContentCardAssembler`,
  `/contents/details` ou `ContentService`.
- **A seção Upcoming da Home é personalizada pelo viewer e compartilha a projeção do calendário**
  (`CalendarServiceImpl.getUpcoming`, `SummaryServiceImpl.getHomeSummary`): a seleção usa o
  `viewerId` autenticado, considera datas a partir de hoje de forma inclusiva, mantém os agrupamentos
  e os metadados de `CalendarEventDTO` e limita a resposta a seis eventos. Se o TMDB estiver
  indisponível nesse bloco, `summary/home` preserva o restante da Home e retorna `upcomingReleases: []`;
  a leitura mensal do calendário mantém seu erro `502`.
- **`releaseContext` é somente fonte comprovada** (`CalendarEventAssembler`): `releaseTime` só vem de
  timestamp de lançamento de filme parseável na região preferida; episódios e temporadas normalmente
  têm apenas `air_date` e permanecem sem horário. `network` só é exposto quando os nomes de rede não
  vazios da série são unânimes. Conflitos, mistura de nulo com valor e ausência de fonte viram `null`.
- **A granularidade é derivada do evento** (`CalendarEventAssembler`): não há parâmetro `granularity`.
  `SERIES`/`SEASON` só agrupam snapshots completos com uma única data; caso contrário a resposta
  permanece em `EPISODE`. Eventos sem data e a temporada 0 são excluídos.
- **`backdropPath` do envelope usa o primeiro evento retornado** (`CalendarServiceImpl.getMonth`): o
  metadata é resolvido uma vez pelo cache TMDB já existente; filmes usam seu próprio `tmdbId`, enquanto
  EPISODE/SEASON/SERIES usam o `seriesTmdbId`. O resultado é o `file_path` cru do TMDB; sem evento, imagem ou
  metadata disponível, o campo é `null` e a falha opcional não altera a resposta dos eventos.

## Trending

- **Janela e tamanho sao listas fechadas** (`TrendingController`) — `timeWindow` e obrigatorio e aceita
  somente `day` ou `week`; `size` assume 12 quando omitido e aceita somente 12 ou 21. A validacao
  acontece antes do rate limit, portanto requisicoes invalidas nao consomem quota.
- **Quota e isolada por viewer autenticado** (`TrendingController`) — a chave e `trending|<viewer UUID>`
  e permite 30 requisicoes em cinco minutos; o endpoint nao aceita um identificador de usuario no
  request e preserva a autenticacao por cookie JWT existente.
- **Trending e um proxy agregado sem persistencia** (`TrendingServiceImpl`) — o idioma preferido do
  viewer e enviado ao TMDB nas chamadas independentes de filmes e series. Cada secao preserva a ordem
  externa, limita-se a `size`, nao busca paginas adicionais e usa `TmdbImagePathBuilder.posterPath` para
  devolver os paths crus de poster do TMDB.
- **Falha externa invalida o agregado inteiro** (`TrendingServiceImpl`/`GlobalExceptionHandler`) —
  resposta 404 do TMDB vira secao vazia, mas indisponibilidade de filmes ou series lanca
  `TmdbUnavailableException` e retorna `502 Bad Gateway`, sem resposta parcial.
- **TMDB permanece a fonte do ranking** (`TrendingServiceImpl`): `popularity` e `tmdbVoteAverage` são
  campos externos e não representam estatísticas ou atividade da comunidade Watchwise. A continuação
  por `/trending/{type}` busca apenas a seção solicitada e valida `page <= 500` antes do rate limit.
- **Média comunitária é pública e não reordena Trending** (`TrendingServiceImpl`, `ContentCardAssembler`,
  `ContentStatsServiceImpl`) — `/trending` e `/trending/{type}` retornam `communityAverageScore` nos
  cards usando o agregado público existente: scores de DiaryEntry para MOVIE e ContentRating atual
  para SERIES. Sem Content local ou score público, o valor é null. A estatística é resolvida depois
  do cache TMDB e não altera a ordem recebida do TMDB.
- **Watchlist é estado privado do viewer** (`TrendingServiceImpl`, `ContentCardAssembler`,
  `ContentViewerStateServiceImpl`) — `/trending` e `/trending/{type}` preenchem
  `viewerState.inWatchlist` usando a Watchlist do usuário autenticado. Sem referência Content local ou
  entrada correspondente, o valor é `false`; o estado do viewer é montado fora do cache TMDB.
- **Data completa de lançamento acompanha o ano** (`TrendingServiceImpl`) — `releaseDate` preserva a
  data válida do TMDB (`release_date` para MOVIE, `first_air_date` para SERIES), inclusive para itens
  já lançados; valores ausentes ou inválidos permanecem `null`.
- **Cache de Trending separa página e viewer** (`TmdbClient`, `TrendingServiceImpl`): tipo, janela,
  página e idioma formam a chave do cache compartilhado. A página TMDB é cacheada antes da montagem
  do card; `viewerState` é resolvido depois e nunca é armazenado nesse valor compartilhado.
- **Backdrop principal fica no primeiro filme do agregado** (`TrendingServiceImpl`): `GET /trending`
  expõe o `backdropPath` TMDB somente em `movies[0]`. Se a lista estiver vazia ou o primeiro filme
  não tiver backdrop, nenhum card recebe um valor; a rota de continuação não faz enriquecimento extra.
- **Cards Trending incluem a referência local sem persistir durante a leitura** (`TrendingServiceImpl`,
  `ContentCardAssembler`): `contentId` corresponde ao `Content.id` já existente para o par tipo/TMDB;
  fica nulo quando a referência ainda não foi criada. TMDB `tmdbId` continua sendo uma identidade
  diferente e nunca substitui o UUID local nas rotas de avaliação.
## Summary

- **Nota TMDB na Home é distinta da média comunitária** (`ContentCardAssembler`, `HomeNextEpisodeAssembler`) —
  `recentlyWatched[].card.tmdbVoteAverage` vem dos metadados TMDB do conteúdo e
  `nextEpisodes[].tmdbVoteAverage` vem do próximo episódio. Nenhum dos campos substitui
  `communityAverageScore`.
- **All Time separa o ranking histórico do rating atual** (`AllTimeStatsReaderImpl`, `CurrentRatingSummaryReader`,
  `SummaryServiceImpl`): `topRated`/`bottomRated` existentes continuam sendo `DiaryEntry`; os novos campos
  `currentSeriesAndSeasonTopRated`/`currentSeriesAndSeasonBottomRated` usam `ContentRatingSummaryDTO`
  para SERIES/SEASON. Um rating não recebe ID de diário nem é tratado como review.
- **Projeções contam títulos concluídos, não eventos de episódio** (`DiaryEntryRepository.findHomeWatchAggregate`,
  `countDistinctTitlesByGenreAndUserIdForSeries`, `AllTimeStatsQueryRepository`): estatísticas históricas
  de séries combinam episódios, marcadores legacy ainda presentes e projeções de conclusão, deduplicando
  por série. Contagens de episódios e runtime continuam apenas nos eventos de MOVIE/EPISODE.
- **Cards de Summary são aditivos e não substituem rankings/aggregates** (`SummaryServiceImpl`,
  `ProfileSummaryReaderImpl`, `AllTimeStatsReaderImpl`): os leitores deduplicam coordenadas do
  conjunto selecionado, pedem `BASIC_METADATA` e `STATS` somente quando o bloco precisa, e deixam
  `recentWatched`, `topRated`, `bottomRated`, runtime e contadores intactos quando o card está parcial
  ou indisponível. Month preserva `topLongestMovies` e acrescenta `topLongestMovieCards`.
- **Summary não usa detalhe completo nem cria referências em leitura** (`ContentCardAssembler`):
  ranking visual não chama `/contents/details`/`ContentDetailsService` e não chama
  `ContentService.getOrCreateReference`. Visibilidade do resumo é validada antes da montagem, e
  posters customizados seguem o dono do perfil consultado.

- **`recentWatched` do Month in Review e limitado ao tipo de titulo pedido** (`SummaryServiceImpl.getMonthInReview`) —
  `type=MOVIE` consulta entradas de filmes e `type=SERIES` consulta somente entradas de series; entradas de
  `EPISODE`/`SEASON` nunca aparecem nessa lista. O tipo interno `EPISODE` continua sendo usado apenas para
  metricas de tempo, notas e contagens de series.
- **`bottomRated` preserva a ordem estrita de menor para maior score** (`SummaryServiceImpl.sortBottomRated`) —
  ao contrario de `topRated`, a lista nao promove membros do Top5 para o inicio, pois essa promocao quebraria
  a semantica de ranking da pior nota primeiro. `firstWatched` e `lastWatched` em
  `MonthInReviewResponseDTO`/`YearInReviewResponseDTO` sao `DiaryEntryResponseDTO` completos, escolhidos
  por `watchedDate` e contendo o conteudo e a data assistida, em vez de expor somente uma data.

- **`type` é obrigatório e escopa toda a resposta, sem variante agregada** (`GET
  /users/{userId}/summary?type=MOVIE|SERIES`, `SummaryServiceImpl.getSummary`) — mesmo padrão de
  `Top5Entry`/`WatchlistEntry`/`DroppedEntry`: o cliente troca de aba (Filme/Série) e chama de novo, em
  vez do backend devolver os dois tipos numa única resposta maior. `type` fora de `{MOVIE, SERIES}`
  (incluindo `null`, ausente) é `400` — validado no service, não via `@RequestParam(required = true)`,
  pra devolver o `ApiError` padrão do projeto em vez do erro de parâmetro ausente default do Spring (ver
  `CLAUDE.md` § "Don't let Spring's default error bodies leak through").
- **`GET /users/{userId}/series/{seriesTmdbId}/episode-ratings` (`getEpisodeRatingsGrid`) faz `trim()`
  em `seriesTmdbId` antes de checar vazio, não só depois** (`SummaryServiceImpl.getEpisodeRatingsGrid`,
  corrigido 2026-09-06 — item 5 de `docs/pending/erros-silenciosos-sem-400-2026-09-04.md`) —
  `io.micrometer.common.util.StringUtils.isEmpty` só checa `null`/`length()==0`, sem trim embutido; um
  `seriesTmdbId` composto só de espaços passava nessa checagem, chegava em
  `findEpisodeEntriesBySeriesForUser(userId, "   ")`, não encontrava nada, e o endpoint devolvia `200`
  com `episodes: []` em vez de rejeitar com `400` — mesmo padrão de `trim()`-antes-de-checar já usado
  em `ContentServiceImpl.normalize`/`trimOrNull` e `UserServiceImpl.getUsersByUsername`, só que faltava
  aqui.
- **`GET /users/{userId}/episode-ratings-map` inclui séries concluídas e deduplica episódios**
  (`SummaryServiceImpl.getEpisodeRatingsMap`/`DiaryEntryRepository.findEpisodeSeriesCountsByUserId`) —
  a lista é derivada das `DiaryEntry` de `EPISODE` do usuário, sem excluir uma série que também tenha
  o marcador de conclusão `SERIES`. A contagem assistida usa pares distintos de
  `(seasonNumber, episodeNumber)`, ignora rewatches e exclui Specials/temporada 0. O denominador usa
  `SeriesProgressMetadataRefreshService`, portanto soma somente episódios regulares com `air_date`
  válida até hoje; o endpoint compartilha a política de snapshots e devolve `502` quando uma série sem
  snapshot não pode ser carregada do TMDB.
- **Sem `SummaryService` de domínio próprio — é só orquestração sobre consultas que já existem** —
  `SummaryServiceImpl` não introduz regra de negócio nova; cada campo da resposta reaproveita uma query
  ou serviço de `Diary`/`Dropped` já existente, só adicionando o filtro por `type`.
- **`totalTheaterVisits` em `AllTimeStatsResponseDTO` reaproveita a mesma contagem do perfil, sem
  filtro extra** (`SummaryServiceImpl.getAllTimeStats`, `DiaryEntryRepository.countByUserIdAndWatchedInTheaterTrue`
  — ver § User / Auth) — `GET /users/{userId}/summary/all-time` não escopa por `type`, então essa
  contagem é a mesma all-time de `UserResponseDTO`/`PublicUserProfileDTO`, só duplicada aqui porque a
  tela de All Time Stats não faz uma chamada extra a `GET /users/{userId}` só por esse campo.
- **All Time Edition é uma projeção separada da resposta combinada** — `GET /users/{userId}/summary/all-time/edition?type=MOVIE|SERIES`
  retorna somente a edição solicitada. MOVIE usa `DiaryEntry` MOVIE; SERIES usa `DiaryEntry` EPISODE para
  contagem, runtime e histograma de notas, e o `Content` SERIES pai para título, gênero, país, década e
  ranking por título. A resposta combinada de `GET /users/{userId}/summary/all-time` preserva seus
  campos legados e acrescenta cards aditivos aos blocos `mostLoggedContent`, `topRated` e `bottomRated`.
- **Profile summary keeps event metrics separate from series opinions** (`ProfileSummaryDataReaderImpl`): `watchTime` sums MOVIE and EPISODE DiaryEntry events; SERIES ratingsDistribution uses one current ContentRating per series. Series/season completion projections do not add runtime or duplicate episode counts.
- **Profile episode rating metrics use one latest DiaryEntry score per episode coordinate** (`ProfileSummaryQueryRepository.countLatestScoresByUserIdAndContentType`, `ProfileSummaryDataReaderImpl.readEpisodeRatings`) — rewatches do not add another rating to the episode histogram or average. `episodeRatings` remains separate from the current ContentRating distribution for SERIES.
- **Recent series activity includes a distinct watched episode count** (`ProfileSummaryQueryRepository.countDistinctEpisodesBySeriesTmdbIds`, `ProfileSummaryDataReaderImpl.addWatchedEpisodeCounts`) — repeated DiaryEntry events for the same Content episode count once, and only series already present in the six recent activity rows are queried.
- **Cards de série no Summary próprio carregam nota atual e versão juntas** (`ProfileSummaryDataReaderImpl`, `ProfileSummaryReaderImpl`): a consulta agrupa os IDs locais de séries de Top 5, atividade recente e reviews e lê `score`/`version` da mesma linha `ContentRating`. O estado fica limitado ao dono do perfil; visitantes recebem `viewerState` nulo. Séries sem nota têm ambos os campos nulos.
- **Profile summary highlights expose the TMDB backdrop** (`ProfileDisplayMetadataResolverImpl`): MOVIE/SERIES highlights return `backdropPath`, never fall back to `posterPath` when TMDB has no backdrop; `customPosterUrl` remains a separate owner-specific override.
- **Series genre counts derive only from episode events** (`ProfileSummaryQueryRepository`): a series is represented by its `seriesTmdbId` and counted once per requested window, regardless of multiple episodes or rewatches. There is no direct SERIES DiaryEntry log; MOVIE counts retain their existing event/window semantics.
- **`recentActivity` usa eventos de filme e projeções atuais de conclusão de série** (`ProfileSummaryDataReaderImpl`, `ProfileSummaryQueryRepository`) — mescla esses dados com `DroppedEntry`, ordena por data e limita a seis. Projeções vencidas ou com revisão/agenda incompatíveis não aparecem como conclusão. Cada item inclui `id` e `source`: `DIARY_ENTRY` aponta ao evento MOVIE, `SERIES_COMPLETION` à projeção derivada e `DROPPED_ENTRY` ao item abandonado. Se existir uma projeção SERIES atual bloqueada por marcador de calendário SERIES ausente/incompleto, o `DiaryCompletionServiceImpl` força a sincronização remota do calendário antes de expor o resultado; após a versão do marcador mudar, recalcula as projeções. `ProfileSummaryReaderImpl` faz o mesmo refresh depois de validar a visibilidade do perfil. TMDB indisponível ou calendário ainda incompleto mantém a projeção oculta e permite nova tentativa após o cooldown.
- **`recentEpisodes` e `recentReviews` usam fontes diferentes por tipo** — `recentEpisodes` permanece limitado aos quatro eventos EPISODE mais recentes; `recentReviews` combina reviews MOVIE do DiaryEntry, ou para SERIES reviews EPISODE do DiaryEntry e ContentReview escritos de SERIES/SEASON. `ProfileDiaryPreviewSource` indica se o ID é DiaryEntry ou ContentReview; o preview não expõe texto nem contadores sociais.
- **Checagem de visibilidade duplicada de `DiaryEntryServiceImpl.assertCanViewDiary`, não
  compartilhada** (`SummaryServiceImpl.assertCanViewSummary`) — mesma decisão de design já usada
  entre `Comment`/`UserList`/`UserListItem`/`Like` (cada consumidor mantém sua própria cópia da regra
  padrão de perfil público/dono/segue-aceito em vez de extrair um helper comum).
- **`GET /users/{userId}/summary/home` usa janela rolante de 30 datas inclusivas a partir de hoje, não mês
  calendário** (`SummaryServiceImpl.getHomeSummary`, `windowStart = LocalDate.now().minusDays(29)`) —
  diferente de `watchCountByDayLast30Days`/`genreCountsMoviesLast30Days`/`genreCountsSeriesLast30Days`
  do Month in Review, que são escopados por `YearMonth` (dia 1 até o último dia do mês).
  A tela Home usa `countEntriesByGenreAndUserIdForMoviesAndWatchedDateBetween` para filmes e
  `countEpisodeEntriesByGenreAndUserIdForSeriesAndWatchedDateBetween` para episódios: cada DiaryEntry
  de EPISODE conta individualmente, inclusive rewatch, usando os gêneros da série-pai. Essa métrica é
  exclusiva da Home e não altera a regra de títulos distintos de Month/Year/All Time. `watchCountByDayLast30Days` é a única query nova (`countByUserIdAndWatchedDateBetween`,
  `COUNT` por dia agrupando `MOVIE`+`EPISODE`, diferente de `minutesPerDay` do Month in Review, que soma
  minutos e é escopado a um único `type` por vez).
- **`recentlyWatched` da Home ordena pelo momento assistido antes do limite**
  (`SummaryServiceImpl.loadHomeRecentlyWatchedEntries`, `DiaryEntryRepository.findRecentHomeEntries`) —
  uma query combina MOVIE+EPISODE e ordena por `watchedAt`, com `watchedDate` interpretado à meia-noite UTC como fallback e
  `createdAt` quando ambas as datas estão ausentes; `createdAt` e ID desempatarão resultados. Assim,
  uma importação recente não passa à frente de um evento assistido depois. Diferente de
  `recentActivity` do Perfil, não mescla `DroppedEntry` — "coisas assistidas" da Home é só o que foi
  de fato assistido, sem o lado abandonado.
- **`recentlyWatched` preserva o nome do episódio e expõe o título da série separadamente**
  (`SummaryServiceImpl.toHomeRecentlyWatched`, `HomeRecentlyWatchedDTO`): `card.title` permanece o
  nome do episódio; `seriesTitle` contém o título da série-pai quando o TMDB o fornece, ou null.
  O card continua identificado pelas coordenadas do episódio. Cards de feed e outras rotas não são alterados.
- **O resumo da Home expõe o backdrop da DiaryEntry mais recente**
  (`SummaryServiceImpl.latestWatchedBackdropPath`) — usa a primeira entrada na mesma ordenação de
  `recentlyWatched`; MOVIE usa seu `backdrop_path` e EPISODE usa o `backdrop_path` da série-pai. O valor é nulo sem
  histórico ou quando o TMDB não fornece a imagem. A resolução reutiliza o cache de metadados dos
  cards montados na mesma resposta.
- **A projeção `recentlyWatched` da Home é compacta** (`HomeRecentlyWatchedDTO`) — retorna somente
  conteúdo exibível, `score`, `watchedDate`, pôster customizado e fotos de perfil dos companheiros;
  comentários, likes, nomes de companheiros, `createdAt` e `updatedAt` ficam nas telas completas de
  diário/feed, não na Home.
- **`nextEpisodes` da Home preenche até quatro cards em ordem de episódio assistido mais recente**
  (`SummaryServiceImpl.getHomeSummary`/`loadHomeNextEpisodes`, `DiaryEntryServiceImpl.getHomeNextEpisodeCandidates`/
  `DiaryEntryServiceImpl.assembleSeriesProgressRows`,
  `SeriesProgressReadRepository.findCandidatesByUserId`, `HomeNextEpisodeAssembler`) — os
  candidatos são ordenados pela data efetiva assistida decrescente e, em empate, pelo `created_at`
  decrescente do evento DiaryEntry selecionado; `seriesTmdbId` crescente é o desempate final. A Home
  carrega os candidatos ordenados uma vez, consulta snapshots por lote e ignora o candidato quando o
  progresso global calculado é 100% antes de aplicar o limite de quatro cards. A apresentação monta os
  próximos episódios em paralelo sem buscar o título do último assistido. A leitura para ao montar
  quatro cards utilizáveis ou esgotar os candidatos e não calcula o agregado público de progresso.
  Séries completas
  permanecem na origem do progresso e futuras temporadas não as recolocam em Continue Watching. Candidatos sem
  próximo episódio resolvido são omitidos; uma indisponibilidade em lote posterior preserva os cards
  já montados, enquanto uma indisponibilidade na leitura inicial resulta em lista vazia. O backend
  enriquece os cards com progresso da série, título, still,
  duração, data e média comunitária quando há referência local. O card não inclui score do usuário nem
  ação de rating, porque representa somente episódios ainda não assistidos.
- **`topWatchCompanions` (Month/Year/All Time) reaproveita as tags de `WatchCompanion` já
  existentes, não infere overlap entre diários** (`SummaryServiceImpl.computeTopWatchCompanions`/
  `computeTopWatchCompanionsAllTime`, `WatchCompanionRepository.
  countGroupedByCompanionUserIdAndContentTypeAndWatchedDateBetween`/
  `countGroupedByCompanionUserIdAndContentTypeIn`) — "seguidores" aqui significa pessoas que o
  dono segue, não quem o segue, porque `WatchCompanion` só permite marcar a primeira direção (ver
  § DiaryEntry, "Assistido com"). Top 3, contando cada tag (rewatches incluídos), sem desempate
  explícito no 3º lugar (mesmo padrão de `mostLoggedContent`/`topSeriesByWatchTime`, só `ORDER BY
  count DESC`). Month/Year escopam por `type` (`MOVIE`/`EPISODE`, mesma conversão SERIES→EPISODE
  do resto da resposta) e pela janela de data já calculada pro resto do endpoint; All Time combina
  `MOVIE`+`EPISODE` sem filtro de data, mesmo padrão de `watchCountByDecade`/`watchCountByCountry`.
  SEASON/SERIES (marcadores automáticos de conclusão) nunca entram, porque o filtro de tipo usado é
  sempre `MOVIE`/`EPISODE`, nunca `SEASON`/`SERIES`. Companion que o dono deixou de seguir depois de
  marcar continua contando — a regra de "só quem você segue" vale só na criação da tag
  (`DiaryEntryServiceImpl.validateCompanions`), não retroativamente. Sem checagem de privacidade
  nova — quem já pode ver o summary já podia ver cada `DiaryEntry.watchedWith` individualmente.

### Episode Ratings

- **A grade lista coordenadas regulares lançadas e exclui Specials/futuros** (`SummaryServiceImpl.getEpisodeRatingsGrid`,
  `EpisodeRatingsReleasedEpisodes`) — temporadas 0 e coordenadas sem lançamento válido até hoje não entram; as demais
  coordenadas entram mesmo quando não há nota pessoal ou comunitária.
- **Notas comunitárias usam perfis públicos e deduplicam rewatches por usuário/coordenada**
  (`DiaryEntryRepository.findLatestPublicEpisodeRatingAggregatesBySeriesTmdbId`) — considera somente DiaryEntry
  com score de usuários com `isProfilePublic = true`. Para cada `(seriesTmdbId, seasonNumber, episodeNumber)` de cada
  usuário, vence o registro com maior `watchNumber`, depois `createdAt` mais recente e `id` maior; a média e a contagem
  são calculadas com no máximo uma nota por usuário/coordenada. A nota pessoal segue o mesmo desempate entre registros
  avaliados (`findLatestUserEpisodeScoresByUserIdAndSeriesTmdbId`); uma passada posterior sem score não apaga a última
  nota disponível.
- **Ausência de nota não vira zero** (`SummaryServiceImpl.getEpisodeRatingsGrid`) — `score` pessoal e `averageScore`
  comunitário permanecem null sem valor; `ratingCount` correspondente é 0. As médias globais incluem somente notas
  públicas deduplicadas e ficam null quando a contagem é zero.
- **A grade e o mapa usam o proxy leve de metadata do backend** (`SummaryServiceImpl`,
  `EpisodeRatingsMetadataServiceImpl`, `EpisodeRatingsReleasedEpisodes`) — o backend resolve título, ano, imagens e
  coordenadas lançadas; a interface não precisa chamar o TMDB diretamente. Se o TMDB não existir para a série, a
  resposta é 404; indisponibilidade que impeça carregar metadata, coordenadas ou snapshot necessário gera 502.
  Campos de metadata podem ser null quando o dado correspondente não vem do TMDB/cache; `totalEpisodeCount` pode ser
  null quando o snapshot não fornece o total.
- **O mapa pagina depois de calcular a ordem e os totais globais** (`SummaryServiceImpl.getEpisodeRatingsMap`) —
  `page` é 1-based, padrão 1; `size` padrão 12 e aceita de 1 a 100. Primeiro vêm as séries com total conhecido e positivo
  cujo número de episódios assistidos seja igual ou maior que o total. Dentro de cada grupo, a ordem usa a `watchedDate`
  mais recente entre episódios regulares, decrescente; datas ausentes ficam por último e `seriesTmdbId` crescente desempata.
  `backdropPath` é preenchido somente no primeiro item da página e reaproveita a metadata TMDB já resolvida; nos demais,
  retorna null.
  `totalWatchedEpisodeCount` e
  `totalEpisodeCount` referem-se a todas as séries, não só à página; o total geral de episódios é null se algum snapshot
  estiver sem esse dado.
- **Ambos os endpoints respeitam a visibilidade do Summary** (`SummaryServiceImpl.assertCanViewSummary`) — perfil
  público ou o próprio usuário é acessível; perfil privado exige relação de follow `ACCEPTED`, senão retorna 403.

## Feed

- **`DROPPED` pode ser socializado diretamente no feed** (`FeedServiceImpl`) — o item expõe `likesCount` e `likedByMe`, e o `id` aponta para `POST/DELETE /dropped/{droppedEntryId}/like` e `GET/POST /dropped/{droppedEntryId}/comments`.
- **Sem entidade `Post`/`FeedEvent` própria — sete fontes existentes mescladas em tempo de leitura**
  (`FeedServiceImpl.getFeed`) — um "post" é `DiaryEntry` (assistiu), `ContentReview` (review publicada),
  `DroppedEntry` (abandonou), `Top5Entry` (atualizou o Top5), `Pick` (criou um preenchimento),
  `PicksTemplate` (criou um template) ou `UserDailyGameResult` (publicou um resultado terminal)
  de quem o usuário segue (`Follower` status `ACCEPTED`), nunca persistido separadamente. Picks e templates
  entram somente pela criação da linha; editar depois não cria outro evento. Mesmo espírito de
  `SummaryServiceImpl.computeRecentActivity`/`computeRecentlyWatched`, só que agregando vários usuários
  seguidos em vez de um só.
- **Picks usam a visibilidade própria antes da mesclagem do feed** (`PickRepository.findFeedCandidates`) —
  `PUBLIC` aparece para o seguidor aceito, `FOLLOWERS` exige a relação `ACCEPTED` e `PRIVATE` fica fora,
  mesmo quando o autor é seguido. Templates são filtrados pelo `creator` atual; um template que perdeu o
  creator após a exclusão da conta não tem autor para atribuição e não entra no feed.
- **Eventos de Picks usam os previews sociais existentes** (`FeedItemDTO.pick`/`picksTemplate`) —
  `PICK_CREATED` carrega `PickPreviewDTO` e o `PicksTemplatePreviewDTO` relacionado; `PICKS_TEMPLATE_CREATED`
  carrega somente `PicksTemplatePreviewDTO`. Os IDs dos eventos continuam sendo os IDs das linhas originais,
  e o cliente escolhe os endpoints de curtida/comentário pelo `eventType`.
- **`DiaryEntry` com `ignore = true` nunca aparece no feed** (`DiaryEntryRepository.findFeedCandidates`,
  filtro `d.ignore = false`) — EPISODEs criados como degrau de um `POST /diary/bulk` de nível superior
  ficam de fora, evitando que marcar uma temporada/série inteira como assistida gere um post por episódio.
  A conclusão do nível pedido aparece como `DERIVED_COMPLETION` em `/diary/view`, não como uma linha
  persistida ou um evento do feed; reviews escritas e suas interações continuam usando `ContentReview`.
- **`CONTENT_REVIEW` ordena pela publicação, não pela ingestão** (`ContentReviewRepository.findFeedCandidates`,
  `FeedServiceImpl`): só reviews escritas com texto e data de origem entram; `sourcePublishedAt`/`sourcePublishedOn`
  alimentam cursor e ordenação para que importar uma review antiga não a transforme em atividade recente. A
  visibilidade do autor e bloqueios recíprocos são filtrados antes do limite, e uma `DiaryEntry` já mapeada para
  a mesma review fica fora da fonte legacy para não duplicar o evento.
- **`FeedItem.watchedWith` reaproveita o mesmo batch load de `getDiaryEntries`, sem query nova** —
  `FeedServiceImpl.getFeed` chama `WatchCompanionRepository.findByDiaryEntryIdIn` sobre a página de
  `DiaryEntry` que já buscou; só populado pra `eventType=DIARY_ENTRY` (`DROPPED`/`TOP5_UPDATE` sempre
  `null`, já que "assistido com" é conceito exclusivo de `DiaryEntry`). Ver `WatchCompanion` na seção
  `DiaryEntry`.
- **Decisão de arquitetura: pull (query em tempo de leitura), não push (fan-out no write)** — decidido em
  conversa antes da implementação. Fan-out no write exigiria uma tabela `FeedEvent` própria, escrita
  duplicada em todo lugar onde `DiaryEntry`/`DroppedEntry`/`Top5Entry`/`Pick`/`PicksTemplate` são criados, e lógica extra pra
  refletir follow/unfollow e mudança de privacidade retroativamente. Pull resolve tudo isso de graça —
  a lista de seguidos é sempre lida na hora — e só compensaria trocar pra push em escala de contas com
  milhares de seguidores, que não é o caso do Watchwise.
- **Paginação por cursor (keyset), não página numerada** (`FeedServiceImpl.decodeCursor`/`encodeCursor`,
  schema `CursorPageMeta` em `openapi.yaml`) — diferente de todo outro endpoint paginado do projeto
  (`PageRequestFactory`/`PageResponseDTO`). Offset é incorreto aqui, não só menos otimizado: como o feed
  recebe inserts constantes, paginação por número de página desloca o offset entre requests e duplica ou
  pula item ao rolar. Cursor é `base64(createdAt|id)` do último item da página anterior; cada fonte é
  filtrada por `createdAt < cursor.createdAt OR (createdAt = cursor.createdAt AND id < cursor.id)`,
  usando sempre o **próprio** `id` daquela tabela no desempate (nunca compara `id` entre tabelas
  diferentes). Sem `totalElements`/`totalPages` — só `hasNext` + `nextCursor`.
- **Limitação aceita: empate exato de `createdAt` entre fontes diferentes na borda da página** — o
  desempate por `id` só é semanticamente válido dentro da mesma tabela (o cursor guarda o `id` de uma
  única fonte). Um evento de outra fonte com o exato mesmo `createdAt` (até o microssegundo, resolução
  do `TIMESTAMP` do Postgres) do item de corte pode, na borda, ficar de fora ou duplicado numa próxima
  página. Colisão entre chamadas de serviço diferentes é praticamente impossível; a única colisão
  plausível é dentro da mesma fonte (ex.: `POST /diary/bulk` compartilhando um único `now` entre várias
  linhas), caso já coberto corretamente pelo desempate por `id` da própria tabela.
- **`hasNext` via fetch de `size + 1` por fonte, não `COUNT`** (`FeedServiceImpl.getFeed`) — cada uma das
  sete queries (`DiaryEntryRepository`/`ContentReviewRepository`/`DroppedEntryRepository`/`Top5EntryRepository`/
  `PickRepository`/`PicksTemplateRepository`/`UserDailyGameResultRepository.findFeedCandidates`)
  busca `size + 1` linhas; a linha extra (se vier) é descartada antes do merge e vira um flag
  `xHasMore`. `hasNext` final é `true` se a lista mesclada (antes do corte em `size`) tiver sobra **ou**
  se qualquer fonte sozinha tiver o flag — o segundo caso cobre quando uma fonte tem mais itens além do
  buscado mas, depois de mesclada com as outras (menores), o total mesclado não ultrapassa `size`.
- **Evento de Top5 é genérico ("atualizou o Top 5 de {type}"), sem detalhar qual item entrou/saiu**
  (`FeedServiceImpl.toTop5FeedItem`) — decidido em conversa depois de checar `Top5EntryServiceImpl`:
  `shiftUpFrom` (insert) e o shift dentro de `removeEntry` só alteram `position` dos vizinhos, nunca
  `updatedAt` (só existem `insertEntry`/`removeEntry`, sem update-em-lugar), então `createdAt` sozinho já
  é um sinal limpo de "postou" — sem risco de um shift de posição virar post falso. Efeito colateral
  aceito: uma remoção sem inserção correspondente não gera post (não cria linha nova), razoável pra um
  feed social.
- **`TOP5_UPDATE` também carrega a prévia atual ordenada do Top 5** (`FeedServiceImpl` e
  `Top5EntryRepository.findCurrentPreviewsByUserIdsAndType`) — a lista é enriquecida em lote por tipo com os
  pôsteres personalizados do autor e não representa um snapshot histórico da alteração. Eventos antigos
  podem, portanto, exibir a lista que estiver atual no momento da leitura.
- **Curtida/comentário no feed existe para `DIARY_ENTRY`, `DROPPED`, `PICK_CREATED` e
  `PICKS_TEMPLATE_CREATED` — não para `TOP5_UPDATE`/`DAILY_GAME_RESULT`** (`FeedItemDTO.id`) — DiaryEntry e
  DroppedEntry usam os endpoints sociais próprios (`/diary/{id}/...` e `/dropped/{id}/...`); Pick e Template
  reutilizam os endpoints sociais próprios e seus previews carregam contadores/estado de curtida.
  `Top5Entry` continua de propósito fora do alvo de `Like`/`Comment`.
- **Comentários recentes no feed: no máximo três por alvo, mais novos primeiro** (`CommentPreviewAssembler`,
  `CommentRepository.findRecentBy...IdIn`) — `DIARY_ENTRY`/`DROPPED` expõem `commentsCount` e
  `recentComments` no topo do item; `PICK_CREATED`/`PICKS_TEMPLATE_CREATED` expõem `recentComments` dentro de
  `pick`/`picksTemplate`. Cada alvo recebe só os próprios comentários (um Pick nunca herda os do seu template),
  ordenados por `createdAt DESC, id DESC`, no formato `CommentResponseDTO` com `likesCount`/`likedByMe` de cada
  comentário. Alvo sem comentários serializa `commentsCount: 0` e `recentComments: []`; `TOP5_UPDATE` mantém
  os dois campos `null`. A carga é em lote (uma contagem, uma query `ROW_NUMBER() OVER (PARTITION BY alvo)` e
  uma consulta de curtidas por tipo de alvo, nunca uma por item) e só roda no caminho do feed
  (`PickPreviewAssembler.assembleForFeed`/`PicksTemplatePreviewAssembler.assembleForFeed`): as listagens
  comuns de Picks/Templates devolvem `recentComments: []` sem custo extra. O texto de comentários com
  `containsSpoiler = true` é devolvido como nos endpoints de comentários — o servidor não o oculta, cabe ao
  cliente esconder. Sem checagem de visibilidade extra por comentário: os endpoints de comentários
  já exigem a mesma permissão por alvo (`CommentServiceImpl.assert...IsVisibleTo`), e o feed só lista itens de
  quem o viewer segue com `ACCEPTED` e Picks já filtrados por `PickVisibility`.
<!--
  pendência** (`FeedItemDTO.id`) — reaproveita `POST /diary/{id}/like` e `GET`/`POST
  /diary/{id}/comments` já existentes, sem nenhum código novo, porque `DiaryEntry` já é um alvo válido
  de `Like`/`Comment`. `DROPPED`/`TOP5_UPDATE` não devem ter curtida/comentário (decidido em conversa) —
  `DroppedEntry`/`Top5Entry` continuam de propósito fora do `CHECK` de `Like`/`Comment`
  (`Content`/`UserList`/`DiaryEntry` só), sem trabalho pendente aqui (ver `telas.md` § Social).
-->
- **`likedByMe` no topo do `FeedItem` é calculado só para `DIARY_ENTRY` e `DROPPED`** — Picks e Templates
  expõem o estado dentro de `PickPreviewDTO.isLikedByViewer` e `PicksTemplatePreviewDTO.isLikedByViewer`.
- **Visibilidade: seguir com status `ACCEPTED` já é permissão suficiente, sem checagem extra por item**
  (`FeedServiceImpl.getFeed`, via `FollowerRepository.findFollowedIdsByFollowerIdAndStatus`) — mesma
  regra já usada em `assertCanViewSummary`/`assertCanViewTop5`: um `Follower` aceito dá acesso total ao
  que o seguido posta, público ou privado, então o feed não reaplica a checagem de `isProfilePublic` por
  evento.
- **Resultado diário compartilhado mantém os dados da origem, mas a resposta depende do viewer**
  (`FeedServiceImpl`, `UserDailyGameResultRepository.findByUserIdAndDailyChallengeIdIn`) — o resultado
  terminal publicado continua visível a seguidores `ACCEPTED`, com `status`, `attemptsUsed` e `score` da
  origem. `answer` só é incluída quando o próprio viewer tem resultado `COMPLETED` ou `FAILED` para o
  mesmo desafio; até então é `null`. O autor também recebe a resposta porque só pode compartilhar depois
  de concluir ou falhar o desafio. A consulta dos resultados do viewer é feita em lote para os desafios
  selecionados por `UserDailyGameResultRepository.findByUserIdAndDailyChallengeIdIn`; somente resultados
  com `sharedAt` participam, e esse timestamp ordena o merge e o cursor. A resposta usa o snapshot
  persistido do desafio, sem chamada ao TMDB durante a leitura; o evento não tem `likes`, comentários ou
  `watchedWith`.

## Notification

- **Notificações sociais só têm destinatário quando a ação vem de outro usuário** —
  `SocialNotificationServiceImpl.notifyLikeReceived`/`notifyCommentReceived` encerra sem gravar quando
  `actorId` e `recipientId` são iguais. Comentários em `Content` não têm dono destinatário e, portanto,
  `CommentServiceImpl.createCommentOnContent` não dispara notificação. Templates oficiais também não
  têm recipient: `LikeServiceImpl.likePicksTemplate` e
  `CommentServiceImpl.createCommentOnPicksTemplate` só notificam quando o template possui creator.
- **Um agregado social representa uma ação, destinatário e alvo enquanto estiver não lido** —
  `SocialNotificationServiceImpl` usa a chave `(recipient, NotificationType, targetType, targetId)`;
  `uq_notifications_social_aggregate` reforça a mesma invariância no banco. A primeira interação cria
  `interactionCount = 1`; ações seguintes atualizam o mesmo registro, o `latestActor` e a mensagem para
  refletir a contagem plural.
- **Depois da leitura, a próxima ação começa um novo agregado** —
  `SocialNotificationServiceImpl.notifyReceived` apaga o registro lido antes de criar outro com novo
  id, `interactionCount = 1` e `isRead = false`. A operação de unlike em `LikeServiceImpl` reduz apenas
  o contador de likes do alvo; ela nunca reduz `interactionCount` nem desfaz a notificação recebida.
- **A leitura atualiza a idade usada pela retenção** — `NotificationServiceImpl.markAsRead` marca o
  registro do próprio usuário como lido e atualiza `updatedAt`. `NotificationCleanupServiceImpl` remove
  somente tipos sociais com `updatedAt` estritamente anterior a sete dias quando lidos ou trinta dias
  quando não lidos, mantendo a linha exatamente no instante de corte.
- **A limpeza social é limitada a lotes e não toca notificações de sistema** —
  `NotificationCleanupServiceImpl.deleteUntilExhausted` repete lotes de 500 através de
  `NotificationRepository.deleteExpiredSocialNotifications`; o predicado aceita apenas
  `LIKE_RECEIVED` e `COMMENT_RECEIVED`. `RELEASE`, `ANNOUNCED_DATE`, `CANCELLED`, `RENEWED`,
  `NEW_EPISODE` e `FOLLOWED_PERSON_NEW_CREDIT` permanecem fora da limpeza.
- **Eventos de follow criam notificações individuais, sem agregação** —
  `FollowerServiceImpl` chama `FollowNotificationService` depois de persistir a relação:
  um perfil privado gera `FOLLOW_REQUEST` para o dono com o solicitante em `latestActor`; um
  perfil público gera `NEW_FOLLOWER` para o dono; o aceite manual ou automático gera
  `FOLLOW_REQUEST_ACCEPTED` para o solicitante, com o dono em `latestActor`. Rejeitar ou deixar
  de seguir não cria notificação.
- **Tornar um perfil privado público aceita e notifica todas as pendências atomicamente** —
  `UserServiceImpl.updateUser` primeiro faz flush da visibilidade e depois delega a
  `FollowerServiceImpl.acceptAllPendingFollowRequestsFor`; as relações pendentes são bloqueadas,
  mudadas para `ACCEPTED` e as confirmações são gravadas em lote na mesma transação.
- **Resolver uma solicitação de seguir também marca seu aviso como lido** —
  `FollowNotificationServiceImpl.markRequestsRead` atualiza somente os avisos `FOLLOW_REQUEST`
  pendentes dos solicitantes resolvidos, dentro da transação do aceite ou da recusa.
- **Marcar todas as notificações como lidas é idempotente** —
  `NotificationServiceImpl.markAllAsRead` atualiza em lote os avisos ainda não lidos do destinatário.
 - **A leitura visual preserva a notificação mesmo quando um preview falha** —
   NotificationViewAssembler mantém todos os campos de NotificationResponseDTO e acrescenta
   contentCard, person e targetPreview. Falha, ausência ou remoção de metadata TMDB/local produz
   PARTIAL ou UNAVAILABLE; nunca remove a linha nem cria Content durante a leitura.
 - **A página visual é resolvida em lote e é limitada a 20 itens** —
   NotificationServiceImpl.getNotificationsView seleciona primeiro a página do destinatário, usa
   NotificationTargetPreviewReader uma vez para os alvos presentes e resolve cards e pessoas
   deduplicados. totalElements respeita isRead, enquanto totalNotifications e unreadNotifications
   vêm de uma projeção agregada global do destinatário.
 - **Continuação da página visual** (`NotificationServiceImpl.getNotificationsView`) —
   `nextCursor` retoma a leitura pela data e pelo ID da última notificação da página.
   O cursor está associado ao destinatário e a `isRead`. A consulta reaplica os filtros
   e bloqueios atuais e ignora novas notificações acima da posição já percorrida.
 - **A resolução de pessoas é compartilhada com Picks** —
   TmdbPersonPreviewResolver concentra cache, executor limitado e estados de disponibilidade;
   PickTargetPreviewAssembler continua devolvendo PickPersonPreviewDTO, sem alterar o contrato JSON
   existente dos Picks.
 - **Follow e mudança de privacidade são serializados por locks compatíveis** —
  `UserRepository.findByIdForFollowStatus` usa lock compartilhado para permitir vários follows
  simultâneos enquanto impede uma atualização concorrente de `isProfilePublic`; aceite e rejeição
  usam `FollowerRepository.findPendingByFollowerIdAndFollowedIdForUpdate` com lock exclusivo,
  impedindo duas confirmações para o mesmo pedido.

- **`RENEWED` é uma heurística, não um status literal do TMDB** (`ContentChangeDetector.detectTvChange`)
  — o TMDB não tem um status "Renewed" próprio; o sinal usado é o status anterior conhecido ser
  `Ended` ou `Canceled` e o status atual vir como `Returning Series`
  (`ContentChangeDetector.isEndedOrCancelled` + comparação com `"Returning Series"`). `CANCELLED` tem
  prioridade sobre `RENEWED` no mesmo diff: se o status atual é `Canceled`, gera `CANCELLED`
  independentemente do status anterior, e só então (no branch `else if`) a série é avaliada para
  `RENEWED`.
- **Tabela de diff, uma chamada ao TMDB por título rastreado por execução do job**
  (`ContentChangeDetector.detectMovieChange`/`detectTvChange`, chamado a partir de
  `ContentTrackingServiceImpl.processMovie`/`processSeries`):
  - `ANNOUNCED_DATE`: não havia `lastKnownReleaseDate` registrado e o TMDB agora traz uma data de
    lançamento futura (`freshReleaseDate.isAfter(today)`).
  - `RELEASE`: transição de status, não comparação de data — status anterior conhecido, não nulo e
    diferente de `Released`, e o status fresco do TMDB já é `Released`
    (`previousStatus != null && !RELEASED_STATUS.equals(previousStatus) && RELEASED_STATUS.equals(fresh.status())`).
    Corrigido em 2026-08-30 (commit `cdd5fcb`) depois de uma versão anterior baseada em data
    (`!today.isBefore(previousReleaseDate)`) reenviar `RELEASE` todo dia após o lançamento — a condição
    de data permanece verdadeira pra sempre uma vez satisfeita, então só a transição de status garante
    o disparo único.
  - `CANCELLED` (filme ou série): status anterior diferente de `Canceled` e status atual é `Canceled`.
  - `RENEWED` (só série): ver heurística acima.
  - `NEW_EPISODE` (só série): havia um `nextEpisodeAirDate` registrado no estado anterior e essa data já
    chegou ou passou; usa a temporada/episódio já salvos em `TrackedContentState` (não o novo
    `nextEpisodeToAir` da resposta fresca), então o episódio notificado é sempre o que já tinha sido
    anunciado numa execução anterior do job, nunca o mais recente da mesma chamada.
  - `FOLLOWED_PERSON_NEW_CREDIT`: não é um diff sobre um `Content` rastreado — é gerado por
    `FollowedPersonTrackingJob.processCredit` quando um `credit.id()` retornado pelo TMDB para uma
    pessoa seguida não existe ainda em `TrackedPersonCredit` para aquele `TrackedPersonState`.
- **Uma única chamada ao TMDB alimenta vários tipos de notificação de uma vez** — `TmdbClient
  .getMovieDetails`/`getTvDetails` (uma chamada por filme/série rastreado por execução do
  `ContentTrackingJob`) retorna status, data de lançamento e próximo episódio a anunciar num único
  payload; `ContentChangeDetector.detectMovieChange` pode gerar `CANCELLED` ou `RELEASE`/
  `ANNOUNCED_DATE` a partir da mesma resposta, e `detectTvChange` pode gerar `CANCELLED`/`RENEWED` **e**
  `NEW_EPISODE` na mesma chamada (retorna `List<ContentChangeEvent>`, não um único evento) — desenhado
  assim de propósito para não multiplicar chamadas ao TMDB por tipo de notificação.
- **Deduplicação: um `Content` rastreado por mais de uma fonte só é checado uma vez por execução**
  (`ContentTrackingServiceImpl.trackContentChanges`) — o conjunto rastreado é a união de
  `WatchlistEntryRepository.findDistinctTrackedContent` (watchlist) e `DiaryEntryRepository
  .findDistinctInProgressSeriesTmdbIds` (série em andamento no diário), mesclada num
  `LinkedHashMap<UUID, Content>` chaveado por `content.getId()` antes de processar — uma série que está
  tanto na watchlist quanto sendo assistida gera só uma chamada ao TMDB por execução, nunca duas.
- **Conteúdo com status terminal para de ser rechecado diariamente (adicionado 2026-09-05)** —
  `ContentTrackingServiceImpl.processTrackedContent` consulta só o status (`TrackedContentStateRepository
  .findLastKnownStatusByContentId`, projeção leve, sem carregar a entidade inteira) antes de decidir se
  chama o TMDB; se o último status conhecido já é terminal pro tipo (`Released`/`Canceled` pra `MOVIE`,
  `Ended`/`Canceled` pra `SERIES` — constantes públicas em `ContentChangeDetector`), pula o item sem
  nenhuma chamada TMDB. Motivação: esses estados nunca mudam sozinhos (um filme já lançado não some, uma
  série encerrada não solta episódio novo), então rechecar todo dia era desperdício puro. Conteúdo sem
  `TrackedContentState` ainda (baseline nunca estabelecido) sempre é checado normalmente. A única forma
  de "descongelar" um item pulado é o caminho de revival descrito abaixo.
- **Estreia de série e nova temporada anunciada reaproveitam `RELEASE`/`ANNOUNCED_DATE`, sem
  `NotificationType` novo (adicionado 2026-09-05)** — `ContentChangeDetector.detectTvChange`:
  - Emite `RELEASE` quando o status anterior era de pré-lançamento (`Planned`/`In Production`/`Pilot`)
    e o status fresco vira `Returning Series` ou `Ended` — fecha a lacuna de "série estreou" que antes
    só disparava incidentalmente via `NEW_EPISODE`, e só se já houvesse uma data conhecida numa rodada
    anterior.
  - Emite `ANNOUNCED_DATE` (com `seasonNumber` preenchido, diferente do uso em filme) quando a
    temporada de maior número em `fresh.seasons()` (`TmdbSeasonSummary`, agora também exposto em
    `TmdbTvDetails` — mesmo endpoint `/tv/{id}`, sem custo extra de chamada) passa de sem data conhecida
    pra uma data futura conhecida (`ContentChangeDetector.latestSeason`, exclui a temporada `0`/
    Specials). É o sinal mais cedo disponível — `seasons[].air_date` fica conhecido antes de
    `next_episode_to_air` populado, que depende de dado no nível de episódio. `TrackedContentState`
    guarda a temporada/data mais recente já vista (`lastKnownSeasonNumber`/`lastKnownSeasonAirDate`)
    pra essa comparação.
  - `ContentTrackingServiceImpl.buildMessage` distingue as duas origens de `ANNOUNCED_DATE` pela
    presença de `seasonNumber` no evento (mensagem de temporada vs. mensagem de filme).
- **Público de cada tipo é resolvido de fontes diferentes, por design** (`ContentTrackingServiceImpl
  .notifyWatchers`) — `NEW_EPISODE` notifica quem está assistindo a série no diário
  (`DiaryEntryRepository.findUserIdsWatchingSeries`); os demais tipos gerados pelo diff de conteúdo
  (`RELEASE`, `ANNOUNCED_DATE`, `CANCELLED`, `RENEWED`) notificam quem tem o título na watchlist
  (`WatchlistEntryRepository.findUserIdsByContentId`). Não é uma lacuna: só faz sentido avisar "saiu
  novo episódio" pra quem já está acompanhando a série, e "foi cancelada"/"foi renovada"/"lançou"/"ganhou
  data" pra quem está esperando pra assistir. `FOLLOWED_PERSON_NEW_CREDIT`
  (`FollowedPersonTrackingJob.notifyFollowers`) tem sua própria fonte, independente das duas acima: quem
  segue aquela pessoa (`FollowedPersonRepository.findUserIdsByPersonTmdbId`).
- **Resiliência por item: uma transação física isolada por `Content`/pessoa rastreada, mais um
  catch-and-continue por cima** — `ContentTrackingServiceImpl.processMovie`/`processSeries` e
  `FollowedPersonTrackingJob.processPerson` embrulham a leitura do estado anterior, o diff e o save do
  novo estado num único `NewTransactionExecutor.runInNewTransaction`, para que uma falha ao processar um
  título/pessoa não deixe a transação ambiente do job inteiro em estado de rollback (mesmo padrão
  documentado em `CLAUDE.md` para get-or-create idempotente). Por cima disso,
  `ContentTrackingServiceImpl.processTrackedContent`/`FollowedPersonTrackingJob.processPerson` capturam
  `RuntimeException` por item (`log.warn` e segue para o próximo), então uma falha isolada (TMDB fora do
  ar para um título, erro de rede) não aborta o restante da execução agendada. Em `processSeries`, o
  status anterior é copiado pra uma `String` **antes** de `saveSeriesState` rodar — `saveSeriesState`
  muta o mesmo objeto `TrackedContentState` recebido, então guardar a referência ao objeto (em vez do
  valor) faria qualquer comparação "status anterior vs. fresco" feita depois comparar o status fresco
  contra ele mesmo (bug real encontrado e corrigido durante o desenvolvimento de 2026-09-05).
- **Limitação aceita: sem proteção contra corrida em múltiplas instâncias** —
  `TrackedContentState`/`TrackedPersonState`/`TrackedPersonCredit` têm constraints `UNIQUE` no banco mas
  seus `save` (em `ContentTrackingJob`/`FollowedPersonTrackingJob`) não capturam
  `DataIntegrityViolationException` como o padrão idempotente get-or-create documentado em `CLAUDE.md`
  exige normalmente. Decisão deliberada, confirmada com o dono do projeto: hoje a aplicação roda como
  instância única, sem escalonamento horizontal planejado, então duas execuções concorrentes do mesmo
  `@Scheduled` job nunca competem pela mesma linha de cache. Se a aplicação passar a rodar em múltiplas
  instâncias sem um lock distribuído sobre os jobs agendados, isso precisará do mesmo padrão
  `NewTransactionExecutor` + catch-and-requery já usado em outros get-or-create do projeto.
- **Revival de série congelada é detectado de forma lazy, fora do job diário (adicionado 2026-09-05)**
  — como uma série `Ended`/`Canceled` sai do rastreio diário (ver acima), a única forma de notar que
  ela voltou a ser produzida é via `ContentTrackingService.reactivateAfterRevival(Content, String
  freshStatus)`, chamado por `ContentDetailsServiceImpl.buildSeriesDetails` toda vez que alguém pede os
  detalhes daquele título e o status fresco não é mais terminal. Internamente: se o status **anterior**
  salvo (`TrackedContentStateRepository.findLastKnownStatusByContentId`) também não era terminal, não
  faz nada (não é revival, é só uma série ativa normal); se era terminal, atualiza o
  `TrackedContentState` (tira do estado congelado, reativando o rastreio diário) e dispara `RENEWED`
  pra quem tem o título na watchlist. **Trade-off aceito, não uma lacuna:** troca a garantia de "aviso
  proativo mesmo sem ninguém olhar" por "aviso só quando alguém visitar os detalhes de novo" — só pra
  esse caso raro de revival. Isso introduz a única dependência do pacote `content` sobre o pacote
  `notification` no projeto (inverte a direção usual, já que `notification` é "satélite" e depende dos
  outros) — decisão deliberada, discutida e aprovada com o usuário.

## Calendário mensal de lançamentos

- **Fonte da agenda e escopo do usuário** — `GET /users/me/calendar` monta a agenda a partir dos
  conteúdos MOVIE/SERIES da watchlist e das séries em progresso, usando o `preferredRegion` e o
  `preferredLanguage` do usuário. O estado assistido é consultado separadamente e só altera
  `watchStatus`; ele não remove um episódio já assistido do calendário.
- **Snapshots compartilhados** — `CalendarScheduleSnapshot` guarda fatos externos de filme e episódio
  por identidade TMDB + região + idioma. O calendário não persiste eventos por usuário e não mantém
  cache da resposta mensal personalizada. A seleção diária usa apenas chaves ativas e filtra
  identidade, região, idioma e `nextCheckAt` no banco.
- **Datas e agrupamento** — filmes usam `/movie/{id}/release_dates` com a região preferida e a
  precedência de tipos centralizada em `CalendarMovieReleaseDateSelector`; episódios usam `air_date`
  da temporada. Conteúdo sem data utilizável é ignorado na montagem do mês. Temporada 0 nunca entra.
  Uma temporada ou série só substitui seus episódios por um evento agrupado quando o backend possui
  um marcador de completude confirmado por uma resposta integral; resultados parciais não causam
  agrupamento falso.
- **Falhas externas** — `NotFound` de uma temporada invalida somente os snapshots e o marcador daquela
  temporada; outras temporadas da mesma série permanecem preservadas. Quando a expansão integral não
  consegue comprovar a cobertura da série, a resposta omite a série sem misturar uma resposta parcial
  com snapshots antigos. `Unavailable` numa série produz 502, mesmo havendo snapshot antigo, porque a
  resposta não consegue comprovar a cobertura atual. Um `NotFound` confirmado de uma identidade sem
  temporada específica invalida os snapshots da identidade; para séries, um marcador negativo conserva
  a cadência mensal antes de uma nova descoberta. No refresh de um item individual, a falha transitória
  (`Unavailable`) preserva o snapshot anterior.
- **Estados visuais** — cada evento expõe `RELEASED`/`UPCOMING`, `WATCHED`/`UNWATCHED`/
  `PARTIALLY_WATCHED` e as fontes `WATCHLIST`/`IN_PROGRESS`. O cliente pode aplicar hide/fade em
  qualquer combinação desses estados.
- **Cache e atualização** — datas futuras são rechecadas conforme `CalendarScheduleCadence`; filmes já
  lançados não têm revalidação proativa, enquanto séries podem ser reconsultadas mensalmente para
  descobrir novas temporadas. A data dessa descoberta fica em `last_discovered_at`, separada do
  `last_checked_at` das temporadas, para que atualizações frequentes de episódios não adiem a
  descoberta. O usuário também pode atualizar um título ao abrir detalhes frescos.
  Mudanças de fatos invalidam apenas a chave do schedule afetado. Falha de um item preserva o snapshot anterior;
  TMDB indisponível sem snapshot válido resulta em 502 no caminho de leitura, e uma falha isolada do
  job não interrompe os demais itens. Alteração de data não cria notificação automática.
- **`scope_version` é monotônica por marcador de completude** (`CalendarScheduleSnapshotStore`):
  coordenadas, datas, contagens, completude e invalidações incrementam a versão de SEASON/SERIES;
  renovar apenas `last_checked_at` não incrementa. Uma reconciliação completa remove somente marcadores
  de temporadas que desapareceram e preserva as versões das identidades mantidas. Exaustão de `BIGINT`
  falha explicitamente, sem voltar a uma versão antiga. A projeção de diário compara a versão SERIES
  e também as versões SEASON das projeções existentes; os hashes de escopo continuam distintos e nunca
  são comparados entre esses dois níveis.
- **Ausência posterior de data** — uma resposta válida sem `release_date`/`air_date` não inventa uma
  data nem cria evento novo. Uma verificação transitória ou incompleta também não apaga uma data
  anteriormente confirmada; o snapshot conhecido continua disponível para preservar calendários
  históricos e aguarda uma confirmação posterior.

- **Compartilhar resultado no feed é opt-in e acontece uma única vez** (`DailyGameServiceImpl.submitAttempt`/
  `giveUp`, `UserDailyGameResult.markSharedAt`) — `shareOnCompletion` omitido preserva a preferência
  persistida; ligado, o resultado terminal (`COMPLETED` ou `FAILED`, inclusive por desistência) grava `sharedAt`
  uma única vez (`markSharedAt` não sobrescreve). Desistir sem a preferência ligada não publica nada. O toggle
  só é aplicado depois de validar o candidato, então uma tentativa inválida não altera a preferência.

## Daily Games

- **Desafios globais e congelados** — `DailyChallenge` representa um desafio compartilhado por todos os
  usuários para uma data GMT e uma modalidade. `answer_snapshot` e `display_snapshot` são JSONB persistidos
  junto com a imagem e as coordenadas TMDB; a tabela não referencia `Content`, porque também suporta pessoas
  e episódios. A unicidade de `(challenge_date, game_type)` impede mais de um desafio da mesma modalidade
  na data, e `(game_type, answer_key)` impede reutilizar a mesma resposta dentro da modalidade
  (`V59__create-daily-games-tables.sql`).
- **Modalidades e alvos** — `DailyGameType` contém exatamente oito modalidades. `MOVIE_BY_POSTER`,
  `SERIES_BY_POSTER`, `PERSON_BY_FACE` e `EPISODE_BY_FRAME` permitem seis tentativas; as quatro restantes permitem dez. O enum
  também fixa o `DailyGameTargetKind` esperado. A constraint `ck_daily_challenges_game_target_kind` rejeita
  uma combinação de modalidade e alvo incompatível.
- **Coordenadas do alvo** — `MOVIE`, `SERIES` e `PERSON` usam somente `target_tmdb_id`; `EPISODE` usa
  somente `series_tmdb_id`, `season_number` e `episode_number`. A constraint
  `ck_daily_challenges_coordinates` rejeita campos ausentes ou extras, e
  `ck_daily_challenges_positive_coordinates` exige IDs textuais não vazios e números positivos.
- **Pistas ordenadas** — `DailyChallengeHintRepository.findByDailyChallengeIdOrderByPositionAsc` é a
  leitura principal das pistas e `findByDailyChallengeIdInOrderByDailyChallengeIdAscPositionAsc` atende
  leituras em lote. `position` é positivo e único dentro do desafio. As pistas são excluídas pelo banco
  quando o desafio é removido; `DailyChallenge` não expõe uma coleção JPA obrigatória, evitando carregamento
  involuntário de pistas futuras.
- **Estado agregado do usuário** — `UserDailyGameResult` mantém uma única linha por usuário/desafio,
  com `attemptsUsed` e `score` iniciando em zero e nunca negativos. `status` só pode ser
  `IN_PROGRESS`, `COMPLETED` ou `FAILED`; `completedAt` permanece nulo enquanto o resultado não termina.
  A exclusão do usuário ou do desafio remove o resultado por `ON DELETE CASCADE`.
- **Criação concorrente e atualização** — `UserDailyGameResultRepository.insertIfAbsent` usa
  `INSERT ... ON CONFLICT (user_id, daily_challenge_id) DO NOTHING` para que duas requisições concorrentes
  compartilhem a mesma linha. `findByUserIdAndDailyChallengeIdForUpdate` usa lock pessimista antes de
  alterar tentativas ou pontuação; `findByUserIdAndDailyChallengeIdIn` monta estados em lote.
- **Geração idempotente sob lock** — `DailyChallengeGenerationServiceImpl.ensureGenerated` adquire um lock
  advisory transacional com identidade `daily-games|<challengeDate>`, verifica a existência por data/modalidade
  antes de chamar a estratégia e verifica a combinação modalidade/answer key antes de persistir. Cada modalidade
  tenta no máximo `app.daily-games.generation-max-candidates` candidatos; pool vazio, resposta repetida ou dados
  inválidos deixam a modalidade ausente sem reutilizar silenciosamente uma resposta anterior.
- **Estratégias e snapshots globais** — as oito implementações em `dailygame.generation` usam sempre
  `en-US`, escolhem páginas dos endpoints TMDB `top_rated` entre 1 e 20 e congelam IDs, nome/título e imagem
  em snapshots JSONB. As obras-fonte cujo `original_language` normalizado pertence à política de idiomas
  asiáticos são rejeitadas; essa política não filtra as obras internas da filmografia de um ator. Pessoas
  deduplicam o elenco de um filme e uma série pelo ID; episódios exigem temporada regular positiva, episódio
  lançado e número positivo, usando somente `EPISODE:<seriesTmdbId>:<seasonNumber>:<episodeNumber>`. Para
  `EPISODE_BY_FRAME`, a geração secreta exige pelo menos seis caminhos de still distintos e não vazios; o
  endpoint de imagens do episódio é consultado uma vez por candidato, os caminhos válidos são deduplicados
  e invertidos na ordem recebida, e a lista relativa é congelada em `display_snapshot.imagePaths`. O cache
  de 24 horas não participa das tentativas, e um palpite só precisa validar a identidade composta, sem exigir
  que o cliente tenha stills disponíveis.
  Jogos de informação preservam a ordem de plataforma, gêneros, ano, classificação `BR` e créditos definidos
  pela modalidade; campos ausentes são omitidos, nunca fabricados.
- **Política de imagem e pistas** — enquanto `MOVIE_BY_INFO`, `SERIES_BY_INFO`, `ACTOR_BY_MOVIE_FILMOGRAPHY` e
  `ACTOR_BY_SERIES_FILMOGRAPHY` estão abertos, a projeção raw de `DailyChallengeResponseAssembler` retorna
  `imageUrl = null` e `visibleImageUrls = []`. O contrato raw dos jogos de filmografia não retorna fotos das
  obras, personagem ou período; suas entradas são ordenadas pelo ano decrescente e expõem título somente após
  a descoberta. Enquanto abertas, obras ocultas têm `workId = null` também nos itens de
  `attempts[].filmographyFeedback.entries`, e recebem `entryKey` opaco e estável,
  compartilhado com `/play` e derivado do UUID do desafio e da posição congelada da obra, sem usar identidade
  TMDB. Em `COMPLETED` ou `FAILED`, todas as obras elegíveis são reveladas; `highlighted` continua limitado às
  interseções efetivas persistidas, mesmo quando `attempts` não é solicitado. A projeção visual `/play` usa a
  mesma chave e também pode expor `period` congelado do snapshot, quando disponível.
  Na resposta raw, a foto congelada do ator permanece oculta enquanto aberto e é liberada quando o resultado
  fica terminal, junto de `answer.imageUrl`. Os dois
  jogos de informação (`MOVIE_BY_INFO` e `SERIES_BY_INFO`) sempre retornam `hints` vazio, inclusive quando
  existem pistas legadas persistidas. As comparações de informação aparecem em `attempts[].infoFeedback` e,
  na resposta da tentativa, em `currentAttempt.infoFeedback`.
- **Persistência atômica e execução agendada** — desafio e pistas são persistidos somente depois que o candidato
  está validado, na mesma transação; uma falha de banco propaga para rollback. `DailyGameGenerationJob` calcula
  hoje e amanhã pelo `Clock` UTC e captura falhas separadamente por data para manter o scheduler ativo.
- **Retry sem repetição e conflito entre datas** — `DailyChallengeGenerationServiceImpl` mantém as answer keys
  rejeitadas durante o limite de candidatos e as envia às estratégias para excluir o mesmo conteúdo das tentativas
  seguintes. Antes de gerar ou persistir cada modalidade, a transação externa adquire uma única vez
  `daily-games-answer|<gameType>`; a reconsulta vê a linha commitada por outra data e rejeita a chave sem conflito
  de banco. As modalidades seguem a ordem fixa de `DailyGameType.values()`, evitando ciclos entre locks. Desafio
  e pistas permanecem na transação externa por data, preservando rollback atômico dos oito desafios quando uma
  modalidade posterior falha.
- **Metadados TMDB incompletos** — `DailyChallengeInfoSupport` e os geradores de informação ignoram elementos
  nulos em providers, release dates, ratings e produtoras. Certificação é incluída somente quando existe uma
  classificação na região `BR`; a ausência de dados opcionais não produz texto sintético nem falha a data.
- **Reparo de snapshots legados** — `DailyChallengeSnapshotRepairServiceImpl` não consulta o TMDB nem salva
  quando um snapshot de informação já tem ano numérico e ao menos um campo comparável não vazio. Um candidato
  reparado precisa obedecer à mesma completude; a resposta remota também precisa confirmar o ID congelado e
  trazer título/nome não vazio. O reparo usa a imagem já persistida do desafio, mesmo quando o pôster remoto
  desapareceu, e rejeita sem mutação qualquer resposta inválida. Para filmografias, somente uma lista não vazia
  é considerada completa; mapa ou escalar não vazio é substituído pela lista reparada.
- **Estado por tentativa e pontuação** — `DailyGameServiceImpl.submitAttempt` cria ou reaproveita uma única
  linha por usuário/desafio, valida o candidato antes de incrementar `attemptsUsed` e calcula a pontuação como
  `maxAttempts - attemptNumber + 1` somente para a resposta correta. Um erro antes da última tentativa mantém
  `IN_PROGRESS` com score zero; uma resposta correta termina em `COMPLETED`; uma resposta incorreta na última
  tentativa termina em `FAILED`, com `completedAt` preenchido. Qualquer nova tentativa após um estado terminal
  retorna `ConflictException` (409). Para o desafio GMT atual, `appendAttemptDetails` grava em
  `attempt_details` o número, a identidade do candidato e os feedbacks tipados; a limpeza agendada remove
  esse JSONB depois da meia-noite, sem apagar os agregados nem `daily_challenges.answer_snapshot`.
  Os metadados de título, imagem e data são copiados da mesma resposta TMDB já usada para validar o candidato;
  uma tentativa inválida ou uma indisponibilidade não grava esses dados nem altera o resultado.
- **Desistência** — `DailyGameServiceImpl.giveUp` cria a linha agregada se ainda não existir e a encerra como
  `FAILED`, score zero e `completedAt` atual, sem incrementar `attemptsUsed`. Funciona tanto em
  `POST /games/{gameType}/give-up` quanto em `POST /games/{challengeDate}/{gameType}/give-up`; datas futuras
  e resultados terminais são rejeitados. Ambas são mutações e exigem JWT mais cookie/header CSRF.
- **Feedback parcial do episódio** — a resposta da tentativa informa `seriesCorrect`, `seasonCorrect`,
  `episodeCorrect` e `exactMatch`. Os três campos são comparados individualmente, mas somente a coincidência
  dos três encerra `EPISODE_BY_FRAME`; o jogo tem exatamente seis tentativas. O palpite e esse feedback são
  transitórios em `attempt_details` no dia GMT corrente, não um histórico permanente.
- **Sequência visual por tentativa** — `DailyChallengeResponseAssembler` reconstrói as imagens já mostradas
  a partir de `attemptsUsed` e do snapshot global. Um `EPISODE_BY_FRAME` só é servido quando o snapshot possui
  pelo menos seis caminhos distintos e não vazios; snapshots legados menores tornam os Jogos Diários indisponíveis
  em vez de repetir uma imagem como fallback. `imageUrls` completo só é devolvido ao jogador em uma vitória
  terminal; o feed e outros usuários não recebem essa lista.
- **Redação de pistas e respostas** — `DailyChallengeResponseAssembler.view` expõe somente o prefixo de pistas
  permitido por `attemptsUsed + 1` enquanto o jogo está aberto e omite a resposta futura. Em `COMPLETED` ou
  `FAILED`, todas as pistas e a resposta congelada são expostas. `DailyGameRankingServiceImpl.getHistory`
  consulta somente datas anteriores ao dia GMT atual; a resposta só é revelada para resultados terminais,
  enquanto `NOT_PLAYED` e `IN_PROGRESS` permanecem redigidos para permitir a partida histórica sem vazamento.
  `GET /games/{challengeDate}` e a tentativa com data permitem iniciar ou retomar dias passados; resultados
  `COMPLETED` e `FAILED` não podem ser jogados novamente.
- **Candidatos por identidade, não por texto** — `DailyGameAttemptRequest` aceita somente IDs TMDB e, para
  episódios, `seriesTmdbId`, `seasonNumber` e `episodeNumber`; nomes recebidos do cliente não são usados como
  resposta. `DailyGameCandidateValidator` exige identificadores positivos, rejeita campos de outro tipo de alvo,
  confirma a existência no TMDB e não consome tentativa quando a estrutura é inválida, o alvo não existe ou o
  TMDB está indisponível. Episódios usam a identidade composta da série, temporada e episódio em
  `DailyGameCandidateIdentity.answerKey`.
- **Busca hierárquica de episódios** — `DailyGameSearchServiceImpl` limita `q` a 100 caracteres e usa as
  buscas de filme, série ou pessoa conforme o `DailyGameType`; a rota genérica rejeita
  `EPISODE_BY_FRAME`. Esse jogo seleciona primeiro uma série por
  `GET /games/EPISODE_BY_FRAME/search/series?q=...`, depois uma temporada regular positiva por
  `GET /games/EPISODE_BY_FRAME/series/{seriesTmdbId}/seasons`, e então um episódio já lançado por
  `GET /games/EPISODE_BY_FRAME/series/{seriesTmdbId}/seasons/{seasonNumber}/episodes`. As duas listas finais
  não devolvem imagens; episódios usam a identidade composta e exigem nome, número e data de exibição válida.
  Uma série ou temporada inexistente retorna `NotFoundException`/404; uma série ou temporada encontrada sem
  opções retorna lista vazia, e a indisponibilidade do TMDB continua sendo 502.
- **Comparação de informação** — `DailyGameInfoComparisonServiceImpl` devolve `MATCH`, `PARTIAL`,
  `NO_MATCH` ou `NO_DATA` por célula. `NO_DATA` significa ausência de dado comparável no snapshot secreto ou
  no candidato. Listas fazem MATCH apenas com conjuntos iguais e PARTIAL com interseção não vazia; elenco
  exige ao menos três nomes na interseção para MATCH. Ano tem PARTIAL a uma unidade, receita tem MATCH até
  10% e PARTIAL até 30% de diferença, e temporadas e campos escalares exigem igualdade. Direções numéricas
  só aparecem quando o candidato difere do segredo.
- **Filmografia e Major roles** — `DailyGameFilmographyServiceImpl` compara a interseção por chave de obra
  entre o ator secreto e o escolhido. A projeção inicial de uma filmografia aberta inclui as obras elegíveis
  e seus metadados congelados, mas mantém os títulos nulos e `revealed`/`highlighted` falsos; somente obras
  reveladas pela interseção recebem título. Na projeção visual `/play`, `workId` é nulo enquanto a obra está
  oculta e `entryKey` é um UUID estável, escopado pelo desafio e posição congelada, sem derivação do ID TMDB.
  Quando o resultado fica terminal, todas as obras elegíveis revelam título, pôster e personagem; `highlighted`
  e `sharedWith` continuam representando somente interseções reais. A identidade canônica e a semântica de
  envio raw permanecem compatíveis; a redaction de `workId` e o `entryKey` são uma mudança deliberada na
  apresentação raw.
  Snapshots de filmografia ausentes, vazios ou sem nenhuma obra utilizável tornam o read model visual
  indisponível (`DailyGamesUnavailableException`), sem tentativa de reidratação TMDB. Antes de uma mutação
  visual, `DailyGamePlayServiceImpl.preflight` valida o caminho da imagem, os seis frames do jogo de episódio
  e a filmografia essencial; falhas retornam indisponibilidade antes de chegar ao fluxo de gravação com lock.
  Em séries, `majorRoles=true`
  restringe tanto a projeção quanto a interseção a papéis com `episodeCount >= ceil(totalEpisodes * ratio)`,
  onde ratio é 33% para até 6 episódios, 40% para 7–20 e 50% acima de 20. `majorRoles` acompanha a leitura e
  a tentativa; os dois conjuntos de chaves (todos os papéis e papéis principais) são persistidos nos detalhes
  da tentativa atual para permitir reprojeção sem nova consulta ao TMDB. Cada geração compartilha um cache e
  um limite configurável de 50 consultas de detalhes de séries (`app.daily-games.filmography-series-detail-max-lookups`);
  quando o limite acaba, a obra continua no modo de todos os papéis, mas sem denominador é omitida apenas da
  projeção de papéis principais. Na geração, os atores elegíveis preservam a ordem recebida do TMDB e o sorteio
  considera somente os quatro primeiros. Comparações fora da geração continuam consultando o denominador exato.
- **Limite do elenco nos palpites de informação** — `DailyGameInfoComparisonServiceImpl` preserva a ordem
  recebida do TMDB e limita o elenco do candidato aos dez primeiros nomes antes de montar `castFeedback`; o
  elenco congelado do segredo não é truncado.
- **TMDB com retry, cache e falha explícita** — `TmdbClient.callWithRetry` tenta novamente uma vez após uma
  falha `RestClientException`; `cachedLookup` compartilha resultados encontrados e não armazena respostas
  indisponíveis. `TmdbLookupResult.NotFound` vira 400 na validação de um palpite e 404 na seleção hierárquica
  de série/temporada, enquanto `Unavailable` vira `TmdbUnavailableException` (502) nas buscas e tentativas
  que dependem do TMDB.
- **Rankings acumulados e quantidade de jogos** — `UserDailyGameResultRepository.findRankingByGameType` soma
  `score` somente de resultados terminais, conta esses resultados em `gamesPlayed` e filtra por modalidade
  quando solicitado. O ranking geral soma todas as modalidades; a ordenação continua por pontuação total
  decrescente, depois por tentativas agregadas crescentes, com `RANK()` para empates.
- **Dia ausente e geração** — `DailyGameServiceImpl.getToday` exige exatamente as oito modalidades do dia e
  `submitAttempt` exige o desafio da modalidade atual; conjunto incompleto ou dia ausente lança
  `DailyGamesUnavailableException` (503). A geração tenta hoje e amanhã em `DailyGameGenerationJob`; nenhum
  fallback reutiliza resposta quando a modalidade esgota o limite de candidatos.
- **Reparo de snapshots legados na geração** — quando `DailyChallengeGenerationServiceImpl.ensureGenerated` encontra
  uma modalidade já persistida, ele não a regenera: `DailyChallengeSnapshotRepairService` tenta completar apenas
  campos ausentes do `answer_snapshot` de jogos de informação e a filmografia ausente de jogos de filmografia.
  O merge é idempotente, preserva `answerKey`, alvo, coordenadas, imagem e valores já existentes, e é executado
  pelo `DailyGameGenerationJob` para as datas geradas. As leituras de jogos não fazem esse reparo nem chamadas
  remotas para corrigir snapshots.
- **Rankings acumulados** — `UserDailyGameResultRepository.findRankingByGameType` soma somente resultados
  terminais (`COMPLETED` e `FAILED`) por usuário. `DailyGameRankingServiceImpl.getGeneralRanking` agrega todas
  as modalidades e `getRanking` filtra uma modalidade; ambos ordenam por score acumulado decrescente e, no
  empate, por tentativas acumuladas crescentes, sem janela móvel ou reset diário.
- **Resumo visual seguro dos jogos** — `GET /games/today/view` reutiliza o carregamento diário em lote e
   retorna exatamente os oito cards ordenados por `DailyGameType`. Cada card expõe somente modalidade, alvo,
   limite e estado das tentativas, score e imagens já seguras para a tela; não expõe `answer`, `hints`,
   `attempts`, `filmography` nem `imageUrls` completos. Enquanto `MOVIE_BY_INFO`, `SERIES_BY_INFO` ou uma
   modalidade de filmografia está aberta, `imageUrl` permanece nulo e `visibleImageUrls` vazio, preservando
   a redação do desafio. A leitura não cria nem altera `DailyChallenge`, `UserDailyGameResult` ou referências
   de conteúdo; o estado detalhado continua em `GET /games/today`.
- **Pontuação máxima diária é derivada do enum** — `DailyGamesOverviewDTO.totalMaxScore` é a soma atual de
   `DailyGameType.maxAttempts`: quatro modalidades de seis tentativas e quatro de dez, totalizando 64 pontos.
   `currentScore` é a soma dos scores dos oito cards do viewer. O valor 64 é a fonte de verdade da tela e não
   é substituído por uma pontuação derivada de protótipo.
- **Ranking visual em tempo de leitura** — `GET /games/rankings/view` agrega somente resultados com status
   terminal (`COMPLETED` ou `FAILED`) no momento da consulta. Não há snapshot diário nem atualização especial
   do ranking à meia-noite; uma tentativa que termina antes da leitura já participa do agregado e um resultado
   `IN_PROGRESS` não participa. `gameType` nulo agrega todas as modalidades; quando informado, restringe o
   agregado à modalidade solicitada. A página visual usa no máximo 20 itens e o resumo do viewer é calculado
   separadamente da página, sem consultar um `User` por linha do ranking.
- **Métricas do ranking visual** — `daysPlayed` conta `challengeDate` distintos entre resultados terminais,
   enquanto `gamesPlayed` conta esses resultados. `solvedPercentage` é `round(100 * COMPLETED / gamesPlayed)`
   e vale zero quando não há jogos terminais. `averageAttempts` é a média de `attemptsUsed` dos resultados
   terminais, arredondada a uma casa decimal; um viewer sem resultado terminal recebe `0.0`.
- **Corte do Top 200 e resumo do viewer** — a posição usa `RANK()` com score acumulado decrescente e
   `attemptsUsed` acumulado crescente, preservando empates. `inTop200` é verdadeiro quando `rank <= 200`.
   Quando existem pelo menos 200 usuários ranqueados, `top200CutoffScore` é o menor score entre as posições
   até 200; para um viewer fora do corte, `pointsToTop200 = top200CutoffScore - viewer.score + 1`. O cutoff
   e os pontos ficam nulos quando ainda não há 200 usuários ou quando o viewer já está no Top 200. Um viewer
   sem resultado terminal permanece com rank nulo, métricas zeradas e ainda pode receber o cutoff quando ele
   existe.
- **Locks e limites de requisição** — `DailyChallengeGenerationServiceImpl.ensureGenerated` usa locks advisory
  transacionais `daily-games|<challengeDate>` e `daily-games-answer|<gameType>` na ordem fixa das modalidades,
  serializando a resposta global entre datas. `DailyGameController` aplica `RequestThrottler` por usuário a
  buscas (30 requisições em 5 minutos) e tentativas/desistências (20 em 5 minutos), retornando 429. Todas as
  rotas exigem autenticação pelo cookie JWT; os POSTs de tentativa e de desistência alteram estado e exigem
  também o cookie/header CSRF.
- **Gameplay visual é uma projeção aditiva** — `DailyGamePlayServiceImpl` atende as oito modalidades por
  `/games/{gameType}/play` e suas rotas de tentativa/desistência. A leitura usa snapshots e detalhes de
  tentativa persistidos; não consulta TMDB, não cria `Content`, não chama detalhes em lote e não modifica
  `DailyChallenge` ou `UserDailyGameResult`. As rotas raw mantêm a semântica de envio de palpites e recebem
  a alteração de apresentação de filmografia documentada acima.
- **Projeções de informação e filmografia são específicas da tela** — tentativas visuais de
  `MOVIE_BY_INFO` e `SERIES_BY_INFO` incluem `infoFeedback` tipado. Em `SERIES_BY_INFO`,
  `revenueOrSeasons.displayValue` mantém a quantidade de temporadas e `candidateEpisodeCount` acrescenta a
  quantidade de episódios somente para exibição; episódios não entram no cálculo de comparação. O estado
  visual de filmografia lê `period`, contagem de episódios do papel e gêneros do snapshot congelado; monta
  previews do ator, calcula idade na data do desafio e inverte as chaves persistidas para preencher
  `sharedWith` com referências tipadas (`personTmdbId`, nome e `profileUrl`), deduplicadas por ID e na ordem
  da primeira tentativa. Valores ausentes em snapshots antigos permanecem nulos, sem reidratação remota. O parâmetro
  `majorRoles` só afeta `ACTOR_BY_SERIES_FILMOGRAPHY`; é ignorado nos demais tipos.
- **Mídia dos jogos de informação e filmografia só é liberada no estado terminal** — enquanto abertos,
  esses jogos retornam `media=[]` e `answer=null`. Após conclusão ou desistência, a resposta usa o grant
  `ORIGINAL` vinculado ao usuário; uma URL direta do TMDB não é exposta na projeção visual.
- **Tentativas visuais rejeitam candidatos repetidos da data atual** — o caminho visual passa a flag de
  rejeição ao núcleo transacional de `DailyGameServiceImpl`, que verifica a chave canônica do candidato sob
  o lock do resultado antes de inserir a tentativa. As rotas raw mantêm a semântica histórica e continuam
  aceitando a repetição que já era permitida.
- **Mídia visual usa grants opacos e origem revalidada** — `DailyGameMediaServiceImpl` emite grants ligados
  ao usuário, com expiração e variante, valida o caminho atual do desafio antes de acessar o cache e usa um
  cliente TMDB separado sem Authorization e sem redirects. Bytes bem-sucedidos podem ser cacheados; grants
  inválidos, imagens inexistentes e respostas `Unavailable` não são persistidos como mídia válida, e a
  indisponibilidade externa vira `TmdbUnavailableException`/502.
- **Revelação de imagem é monotônica** — as variantes de blur são fatores de redução progressivamente menores
  (`26` até `2`), preservando mais detalhes após cada erro sem expor a imagem original enquanto o jogo está
  aberto. O estado visual de `EPISODE_BY_FRAME` seleciona os seis primeiros caminhos TMDB distintos e válidos
  por `DailyGameFramePaths`; caminhos extras de snapshots legados são ignorados e menos de seis caminhos
  tornam o desafio indisponível.
- **Busca visual enriquecida e limitada** — `DailyGameSearchServiceImpl` aceita `view=true` somente nos quatro
  jogos baseados em imagem, limita o resultado a seis candidatos e reutiliza o cache de metadados de card para
  títulos, imagens, gêneros e número de temporadas. Os jogos de informação e filmografia usam a busca padrão,
  que já retorna título, imagem e data necessários para selecionar o candidato. A busca raw permanece sem
  enriquecimento visual e a busca de episódios continua hierárquica por série, temporada e episódio.

## Person

- **Sem persistência de pessoa ou filmografia** — `GET /people/{personTmdbId}` obtém a pessoa e
  `combined_credits` do TMDB; o backend não cria entidades persistidas para pessoas nem para créditos.
  O agregado TMDB usa cache limitado a 24 horas, chaveado por pessoa e idioma preferido. Créditos não
  disparam chamadas TMDB individuais.
- **Deduplicação de créditos** — créditos de cast e crew que apontam para o mesmo conteúdo são
  consolidados numa única entrada; a informação de papel reúne os papéis distintos disponíveis.
  Papéis nulos ou inválidos não são expostos como valores de enumeração inventados e não invalidam o
  crédito.
- **Percentual da filmografia** — o progresso é calculado contra a filmografia completa retornada pelo
  TMDB, não apenas contra a página atual nem contra os créditos que o usuário já possui localmente.
  Conteúdos sem estado local permanecem no denominador.
- **Semântica de assistido** (`PersonCreditViewerStateResolver`) — filmes dependem de evento de diário.
  Para séries, episódios distintos comparados ao total regular lançado definem o progresso; um estado
  `WATCHED` com passada atual propagado pelo viewer comum continua valendo mesmo que a leitura agregada
  de episódios não contenha todos os eventos. Um marcador `DiaryEntry SERIES` isolado não sobrepõe
  progresso de episódios desconhecido/incompleto; rewatches não duplicam coordenadas.
- **Pertencimento a listas** — `isInList` considera somente itens diretos `MOVIE`/`SERIES` em listas
  do viewer, incluindo contenção por uma lista filha; itens `SEASON`/`EPISODE` não contam e não
  propagam pertencimento à série. O estado não depende de persistir os créditos TMDB.
- **Filtros e paginação** — filtros de tipo/papel são aplicados à lista deduplicada. A paginação e
  seus metadados refletem o conjunto filtrado; dados de estado local são agregados para os créditos
  necessários à resposta, sem uma consulta por crédito.
- **Erros externos e identidade** — pessoa inexistente no TMDB resulta em `404`; indisponibilidade ou
  falha de comunicação com o TMDB resulta em `502`. Uma resposta vazia ou inválida não é tratada como
  confirmação de inexistência.

## Person visual

- **Read model visual separado** — GET /people/{personTmdbId}/view é aditivo e não altera
  PersonResponseDTO nem o contrato raw. PersonAggregateReader e PersonFilmographyNormalizer
  compartilham a leitura agregada do TMDB entre as duas rotas; a filmografia visual nunca chama
  /contents/details, não cria Content e não executa uma chamada TMDB por crédito.
- **Enriquecimento visual em lote** — PersonCreditViewAssembler usa somente Content já existente
  para estatísticas públicas e limita cada consulta de stats a 100 coordenadas. Créditos que ainda não
  têm referência local continuam na resposta com stats nulo/contadores zerados e contentId não é
  inventado. isInAnyList representa UserList customizada e não substitui viewerState.inWatchlist.
- **Estado de séries na filmografia visual** — PersonCreditViewerStateResolver combina o estado comum
  do viewer com atividade direta de série, temporadas e episódios e metadados persistidos de episódios
  regulares lançados. Atividade direta de SERIES é WATCHED; atividade de temporada sem metadado
  suficiente é UNKNOWN com contadores nulos; atividade episódica compara episódios distintos com o
  total lançado, sem contar rewatches nem especiais. A leitura não faz consulta síncrona ao calendário.
- **Hero, filtros e paginação** — o hero escolhe somente créditos com backdrop utilizável, usando
  popularidade, data, título, tipo e ID como desempates; sem backdrop retorna nulo. Participação,
  watchStatus, watchlist, ordenação e direção são aplicados antes da paginação, com no máximo 24 cards
  visuais por página e page=0 como alias da primeira página. followersCount é apenas agregado e não
  revela identidades de seguidores.

## Picks e templates

- **Leituras consolidadas** (`PicksViewService`, `PickServiceImpl.getUserPicksView`) —
  Explore reutiliza as três ordenações com cinco templates por seção. A visão de template
  hidrata as primeiras opções fixas em um lote e, quando solicitadas, carrega as páginas sociais.
  A visão do perfil aplica visibilidade dos Picks e bloqueios antes de paginar.

- **Criação nunca vazia e categorias opcionais** — `PickServiceImpl.createPick` exige pelo menos uma
  selection válida, mas não exige que todas as categorias sejam preenchidas. IDs de categoria
  repetidos são rejeitados antes da persistência, e não existe unicidade entre usuário e template:
  o mesmo usuário pode criar vários Picks independentes para o mesmo template.
- **Elegibilidade global e pessoa aberta** — `PickTargetServiceImpl` aplica o par completo de datas
  do `PicksTemplate` a qualquer alvo de conteúdo (`MOVIE`, `SERIES` ou `EPISODE`), sem recortar o
  período por categoria; `PERSON` ignora essas datas. Categoria `PERSON` em modo `OPEN` consulta a
  busca de pessoas do TMDB, enquanto `FIXED` permanece limitado às opções persistidas (inclusive
  quando a lista de opções está vazia).
- **Cardinalidade de opções por modo** — `PicksTemplateCategoryOptionsValidator` exige ao menos uma
  opção FIXED na criação por `PicksTemplateCreationValidator.validate` e
  `PicksTemplateCategoryServiceImpl.addCategory`; `PicksTemplateCategoryServiceImpl.updateCategory`
  rejeita somente a transição de OPEN para FIXED sem opções. OPEN aceita lista ausente/vazia e
  rejeita lista não vazia. `PicksTemplateOptionServiceImpl.deleteOption` impede, sob os locks já
  existentes, excluir a última opção FIXED sem selections. Categorias FIXED vazias preexistentes
  continuam legíveis e podem ser reparadas por `PicksTemplateOptionServiceImpl.addOption`.
- **Opções fixas têm ordem persistida** (`PicksTemplateOptionRepository`, `PreparedTemplateWriter`, `PicksTemplateCategoryServiceImpl`, `PicksTemplateOptionServiceImpl`): novas categorias gravam as opções na ordem recebida e adições avulsas usam a próxima posição sob lock da categoria. A montagem do template e as páginas de opções usam `display_order` e `id` como desempate.
- **Template fixo planeja alvos antes da gravação atômica** (`PreparedTemplateCreationServiceImpl.prepare`, `PreparedTemplateWriter.createPrepared`, `PicksTemplateServiceImpl.createTemplate`): TMDB e a validação compartilhada de cada opção fixa rodam antes da transação do agregado. O writer verifica digest, owner, referência tipada e duplicatas, recarrega o usuário/role atual e grava template, categorias e opções numa única transação; o plano preparado vence em 24 horas, no limite inclusive, alinhado à validade do job de importação, e timestamps futuros são rejeitados. Duplicata na mesma categoria retorna 409; o mesmo alvo em categorias distintas é permitido. Pessoa ignora o período de elegibilidade e não recebe contexto inferido.
- **Importação de templates Picks** (`PicksTemplateImportHandler`, `TemplateNomineeResolver`, `ImportSemanticFingerprint`, `PicksTemplateImportApplier`): o JSON é validado sincronamente antes de reservar quota ou criar job; o worker grava root, categorias e indicados em `ImportItem`. Alvos por nome usam aliases do tipo de categoria; episódios usam a referência composta série/temporada/episódio; contexto de pessoa só vem do arquivo. Antes de o job ficar `READY`, o handler valida TMDB/eligibilidade fora da transação de escrita, converte alvos inválidos, datas de elegibilidade incompletas/invertidas e indicados repetidos em decisões da prévia, e persiste o prepared plan/digest na geração do root. Se um plano revalidado durante IMPORTING falhar, o job volta a RESOLVING com previewVersion nova e plano antigo removido, para correção antes da escrita. O fingerprint ignora formatação e ordem dos indicados, mas preserva ordem/estrutura das categorias. O applier usa esse hash como identidade e payload hash; o mesmo template é ignorado sem sobrescrever edições locais, enquanto outra ordem de categorias cria outro template. A gravação do agregado com seu link é atômica. O listener finaliza os itens estruturais junto do root sem criar Picks ou vínculos por indicado. Um READY expirado não pode ser confirmado; um root já confirmado pode terminar após o limite original. Se a revalidação externa durante esse apply atrasado falhar, o root e o target voltam à prévia com nova versão e um prazo renovado, sem iniciar escrita parcial.
- **Estrutura congelada somente após uso** — `PicksTemplateCategoryServiceImpl` bloqueia alteração ou
  remoção de categoria que já tenha `PickSelection`; `PicksTemplateOptionServiceImpl` bloqueia remover
  uma opção fixa cujo alvo já foi selecionado. Categoria e opção ainda sem uso continuam administráveis,
  respeitadas as compatibilidades entre `allowedType`, `optionMode` e opções fixas.
- **Exclusão preserva templates preenchidos** — `PicksTemplateServiceImpl.detachOrDeleteTemplate`
  exclui o agregado quando não existe Pick e, se já existe, somente limpa `creator`, preservando a
  origem e todos os dados do template. Antes de excluir ou desvincular, chama
  `ImportLedger.markDeletedByTarget("PICKS_TEMPLATE", templateId)` e marca como `TOMBSTONE` todos os
  vínculos de importação cujo target é aquele template, usando o owner persistido em cada vínculo;
  isso também funciona quando um admin exclui um template criado por outra conta. A administração exige
  creator atual ou `UserRole.ADMIN`, lida diretamente do usuário persistido.
- **Estado derivado do preenchimento** — `PickServiceImpl` e `PickSelectionServiceImpl` calculam
  `EMPTY`, `PARTIAL` ou `COMPLETE` a partir das selections válidas atuais; o estado não é
  persistido. A criação valida todas as selections antes de gravar o Pick, mantendo a operação
  atômica.
- **Validação e integridade de selection** — `PickSelectionServiceImpl` exige que a categoria
  pertença ao template do Pick e valida o alvo conforme a categoria. O upsert substitui a selection
  da categoria sob lock. A exclusão consulta a selection antes de aplicar a regra de cardinalidade:
  uma categoria sem selection retorna 404, e a última selection existente não pode ser removida,
  retornando 409.
- **Visibilidade e ownership** — `PickServiceImpl` permite ao proprietário ler e alterar seus
  Picks; terceiros só veem Picks cuja visibilidade seja `PUBLIC` ou `FOLLOWERS` com relacionamento
  de seguidor `ACCEPTED`. A filtragem considera o owner e a visibilidade persistida do Pick, sem
  aplicar `User.isProfilePublic`. Listagens paginadas usam a mesma filtragem e carregam selections em lote para
  evitar consultas por Pick.
- **Throttling de preenchimento e busca** — `PickCreationThrottleFilter` aplica duas tentativas
  por minuto por usuário autenticado antes do CSRF e do binding MVC, sem duplicar o registro
  servlet. A busca OPEN de opções consome o bucket externo por usuário antes do TMDB; a busca FIXED
  usa somente dados locais e não consome esse bucket.
- **Socialização de Picks e templates** — `LikeServiceImpl` e `CommentServiceImpl` aceitam
  `Pick` e `PicksTemplate` como alvos, mantendo a regra de exatamente um alvo por linha. Likes são
  idempotentes, usam unicidade por usuário/alvo e atualizam `likesCount` sob transação isolada;
  comentários aceitam respostas e exigem que `parentCommentId` pertença ao mesmo Pick ou template.
- **Visibilidade social de Picks** — leitura, curtida e comentário de um Pick usam a mesma regra
  `PUBLIC`/`FOLLOWERS`/`PRIVATE`; templates seguem a política de leitura de templates. A remoção ou
  desvinculação de template preserva os dados sociais quando a linha do template permanece.
- **Previews e resposta própria** — `PicksTemplatePreviewAssembler` calcula em lote contadores,
  estado de curtida, categorias e Picks visíveis. `myPicksCount` conta todos os Picks próprios do
  viewer e `latestMyPickId` aponta para o mais recente por `createdAt`/`id`; previews de Pick limitam
  as categorias respondidas a cinco, em `displayOrder`, mantendo `isValid` estrutural sem chamadas
  externas; a leitura completa do Pick continua revalidando o alvo atual contra TMDB.
- **Ordenação da listagem de templates** — `PicksTemplateServiceImpl.listTemplates` preserva a
  consulta alfabética quando `sort` é omitido; `RECENT`, `MOST_PICKED` e `POPULAR_WEEK` delegam às
  queries paginadas correspondentes do `PicksTemplateRepository`. Os modos que usam o viewer passam
  o `viewerId` autenticado, e `POPULAR_WEEK` considera somente os Picks dos últimos sete dias, com
  `since` calculado uma vez por requisição. A montagem dos previews continua ocorrendo sobre a página
  devolvida pela query, sem reordenar em memória.
- **Score de `POPULAR_WEEK`** — o score rolling (janela móvel) inclusivo de `[agora - 7 dias, agora]`
  soma com pesos iguais a quantidade de likes e comentários do template e a quantidade de Picks
  visíveis para o viewer nessa mesma janela. Picks do próprio viewer sempre entram; Picks `PUBLIC`
  entram para qualquer viewer; Picks `FOLLOWERS` entram somente com relacionamento `ACCEPTED`.
  Picks privados de terceiros ficam fora do score. Templates com o mesmo score desempatam por
  `createdAt DESC` e depois `id DESC`; templates sem atividade na janela não aparecem nessa ordenação.
- **Listagem de Picks por template** — `GET /picks-templates/{templateId}/picks` usa `RECENT` por
  padrão e aceita `POPULAR` (`likesCount DESC`, `createdAt DESC`, `id DESC`) ou `RECENT`
  (`createdAt DESC`, `id DESC`). A consulta reutiliza o predicado de visibilidade de Picks: o dono
  vê todos os seus Picks, terceiros veem somente `PUBLIC` ou `FOLLOWERS` com relação `ACCEPTED`.
  O serviço valida a existência do template, pagina a consulta e reutiliza a montagem em lote de
  previews, incluindo no máximo cinco categorias respondidas por Pick.
- **Preview visual das opções** — `PicksTemplateOptionServiceImpl.getOptionViews` reutiliza a
  busca paginada existente e enriquece somente os alvos da página final. A leitura visual aplica
  `MAX_OPTION_VIEW_PAGE_SIZE=20`; `GET /picks-templates/{templateId}/categories/{categoryId}/options`
  mantém o limite e a semântica raw existentes. `PickTargetPreviewAssembler`
  deduplica coordenadas de conteúdo/contexto e IDs de pessoa durante a montagem, preserva cada alvo
  e sua ordem, usa `ContentCardAssembler` somente com `BASIC_METADATA` e nunca cria referências
  `Content`. Pessoas usam `TmdbClient.getPersonDetails`; ID bruto permanece disponível quando o TMDB
  não retorna metadata. `TmdbClient.getPersonDetails` compartilha o cache de detalhes de pessoa:
  resultados encontrados e não encontrados podem ser reutilizados, enquanto `Unavailable` não é
  armazenado para permitir nova tentativa.
  `PicksTemplateOptionRepository.findByCategoryId` carrega as referências opcionais `content` e
  `contextContent` na consulta da página, com contagem separada e sem carregar coleções. Resultados
  OPEN não representam opções persistidas: `PickOptionViewDTO.id` e o ID do alvo continuam nulos.
- **Leituras pessoais visuais de Picks** — `PickServiceImpl.getMyPicksView` e
  `PicksTemplateServiceImpl.getMyTemplatesView` filtram pelo dono diretamente nas queries paginadas,
  ordenando por `createdAt DESC` e `id DESC`; não aplicam visibilidade de terceiros. O card de Pick
  reutiliza `PickPreviewAssembler` e `PicksTemplatePreviewAssembler` em lote. Seu progresso e
  `answeredCategoriesCount` contam somente selections estruturalmente válidas para categorias ainda
  existentes, enquanto `totalCategoriesCount` inclui todas as categorias atuais. A lista visual
  mostra no máximo cinco respostas válidas em ordem de categoria, com `PickAnswerViewDTO` e
  `PickTargetPreviewDTO`; previews `PARTIAL` e `UNAVAILABLE` permanecem no card. As leituras raw
  existentes permanecem compatíveis.
  `PickSelectionRepository.findByPickIdIn` e `PicksTemplateOptionRepository.findByCategoryIdIn`
  carregam `content` e `contextContent` nos próprios lotes, evitando consultas adicionais por alvo
  durante validação estrutural e mapeamento dos previews raw e visuais. Joins externos preservam
  pessoas sem contexto e os campos nulos das demais formas de alvo.
- **Listagens visuais de Picks preservam a visibilidade** — `PickServiceImpl.getTemplatePicksView`
  reutiliza o predicado de `PickRepository.findVisibleByTemplateRecent`/`findVisibleByTemplatePopular`:
  o dono vê seus Picks, terceiros só veem `PUBLIC` ou `FOLLOWERS` com relação `ACCEPTED`, e
  `PRIVATE` nunca é exposto. `getMyPicksView` por template filtra diretamente pelo usuário autenticado.
  As duas leituras usam `MAX_VISUAL_PICK_PAGE_SIZE=10` e montam targets em lote por
  `PickPreviewAssembler`. A mesma constante limita `PickServiceImpl.getMyPicksView` em
  `GET /users/me/picks/view`; as leituras raw permanecem sem essa alteração visual.
- **Respostas não preenchidas só aparecem no detalhe** — `PickPreviewAssembler.visualAnswers` inclui
  categorias sem `PickSelection` somente em `assembleDetail`, produzindo `PickAnswerViewDTO` com
  `target`/`preview` nulos, `isAnswered=false` e `isValid=false`. Os cards das listagens incluem
  somente respostas existentes e estruturalmente válidas, limitadas a cinco.
- **Detalhe visual inclui todas as categorias e separa comentários** — `PickServiceImpl.getPickView`
  autoriza pela mesma regra de visibilidade de `getPick` e `PickPreviewAssembler.assembleDetail`
  devolve todas as categorias atuais, contagens de progresso e previews visuais. O payload não
  embute comentários; a tela usa `GET /picks/{pickId}/comments` após a leitura do detalhe.

- **Feed visual é aditivo e enriquece somente a página selecionada** (`FeedServiceImpl.getFeedView`,
  `selectRawFeedPage`, `enrichSelectedPage`): fontes são mescladas, ordenadas e cortadas pelo cursor
  antes de likes, comentários, previews sociais ou cards. Candidatos descartados não geram trabalho de
  metadata; coordenadas repetidas na página são resolvidas uma vez.
- **Cards do Feed são básicos e sem estado pessoal** (`FeedServiceImpl.assembleCards`): `card`,
  `top5Preview.cards` e `pickTargetCards` usam `BASIC_METADATA` com `viewerId` nulo. Likes, comments,
  watchedWith, spoilers e previews sociais permanecem nos campos legados e não são colocados no cache
  compartilhado de metadata. Placeholders nulos preservam posições de Top 5; `DAILY_GAME_RESULT` não
  ganha card de Content.
- **Diary de episódio expõe o título da série separadamente** (`FeedServiceImpl.toFeedItemView`):
  `seriesTitle` recebe o título TMDB da série-pai somente em `DIARY_ENTRY` de tipo `EPISODE`; `card.title`
  continua sendo o título do episódio. A coordenada pai é incluída na montagem em lote de cards e o campo
  fica `null` se a referência ou o título não estiver disponível.
- **Metadata de Feed não cria `Content` nem exige detalhe completo** (`FeedServiceImpl`): o serviço usa
  coordenadas dos `ContentRefDTO` já presentes, mais a coordenada SERIES derivada de um DiaryEntry EPISODE,
  e `ContentCardAssembler`; não chama `ContentService.getOrCreateReference` nem `/contents/details`.

## Profile

- **Relação do viewer com o perfil** — `GET /users/{userId}` retorna `SELF`, `FOLLOWING` ou
  `NOT_FOLLOWING` depois da checagem de visibilidade. Solicitação pendente de perfil privado não é
  exposta por essa resposta porque o viewer ainda não pode ler o perfil.
- **Perfil privado mantém banner e contagens sociais visíveis** (`UserServiceImpl.privateProfileWithVisibleBio`):
  para viewer sem follow aceito, `GET /users/{userId}` retorna id, username, nome, bio, foto,
  indicador de privacidade, banner e contagens de seguidores/seguindo com status `ACCEPTED`.
  Data de criação e estatísticas de atividade continuam omitidas; uma relação de bloqueio entre
  viewer e dono ainda reduz a resposta a identidade e estado do bloqueio.
- **Unidades distintas e ratings atuais no resumo** (`ProfileSummaryQueryRepository`): o resumo conta
  filmes por `Content.id` e episódios por `(seriesTmdbId, seasonNumber, episodeNumber)`. `genreCounts`
  inclui passadas projetadas de séries sem convertê-las em episódios/runtime. `ratingsDistribution` de
  SERIES usa o único `ContentRating` atual por usuário; MOVIE continua escolhendo a nota do maior
  `watchNumber` positivo. Rewatches não duplicam séries na distribuição.
- **Atividade recente** — `recentActivity` mistura conclusões MOVIE de `DiaryEntry`, projeções SERIES e
  `DroppedEntry` MOVIE/SERIES. `id`/`source` identificam qual registro originou cada item; conclusão
  SERIES não é uma `DiaryEntry`. `timesWatched` em atividade dropped conta passadas completas anteriores;
  progresso parcial de episódios pertence à tela Progress.
- **Curtidas nas prévias compactas do Profile** (`ProfileSummaryDataReaderImpl.loadLikeMetadata`):
  `recentEpisodes` e `recentReviews` expõem `likesCount` e `likedByMe` sem incluir texto de review ou
  comentários. O campo `source` determina o alvo: `DIARY_ENTRY` usa o contador persistido no diário e
  `/diary/{diaryEntryId}/like`; `CONTENT_REVIEW` usa contagem agregada de curtidas e
  `/reviews/{reviewId}/like`. O estado do viewer é consultado em lote por origem, nunca uma consulta
  por prévia. Reviews da aba Series podem ter alvo SERIES, SEASON ou EPISODE.
- **Leitura otimizada do Profile** — agregações de gêneros, ratings, atividade, destaques e watch time
  pertencem ao adaptador de leitura `ProfileSummaryQueryRepository`, separado do repositório de escrita
  do diário. A montagem consolida posters e companheiros em lote e não faz consulta por card; a hidratação
  TMDB ocorre depois do snapshot transacional e uma indisponibilidade externa remove apenas o destaque
  dependente dela.
- **Profile entrega cards como projeção opcional** (`ProfileSummaryReaderImpl`/`ProfileSummaryDataReaderImpl`):
  `recentEpisodes`, `recentReviews`, `recentActivity` e blocos de Top 5 preservam seus campos antigos
  e acrescentam card com `BASIC_METADATA`/`SOCIAL_METADATA`. O poster customizado é do dono do perfil;
   cards de `recentReviews` EPISODE/SEASON usam `posterPath` da série pai (null se ela não tiver pôster)
   e mantêm o tipo/ref do alvo avaliado; `recentEpisodes` conserva o poster do episódio. Não há batch
   client-side de detalhe nem estado do viewer no cache de metadata.

## Denúncias e moderação

- **O alvo é sempre tipado e a evidência é allowlisted** (`ReportTargetResolverImpl`): os alvos são
  `USER`, `COMMENT`, `REVIEW` (`DiaryEntry` com texto), `USER_LIST`, `PICK`, `PICKS_TEMPLATE` e
  `DROPPED_ENTRY`; TMDB `Content` não é alvo. Cada snapshot JSON textual guarda somente a identidade
  tipada, preview público do autor e os campos de texto/seleção relevantes no instante da denúncia.
  Não serializa entities, e-mail, senha, role, estatísticas ou outros dados privados. Template oficial
  sem creator pode ser denunciado com owner null.
- **Acesso ao alvo respeita a visibilidade normal, com exceção para o par bloqueado** (`ReportTargetResolverImpl`):
  auto-denúncia retorna `400`. Um alvo que o reporter bloqueou ou que o bloqueou pode ser denunciado
  pelo ID conhecido, mesmo que o conteúdo esteja oculto; outros alvos privados inacessíveis retornam
  `404`. Perfil `USER` é reportável pelo ID mesmo quando privado, desde que não seja o perfil do reporter.
  Para um Pick cujo dono não está bloqueado, o bloqueio do template creator não concede essa exceção.
  `UNMARKED_SPOILER` só é válido para `COMMENT` e `REVIEW`.
- **Denúncias agrupam por `(targetType, targetId)` enquanto ativas** (`ReportServiceImpl`):
  `OPEN`/`IN_REVIEW` compartilham um `ReportCase`; a advisory lock `report-target|<tipo>|<id>` serializa
  a criação quando ainda não há linha, com índice parcial único no banco como backstop. Cada reporter
  submete uma vez por case; uma repetição devolve status e timestamp existentes sem duplicar dados.
  Após `RESOLVED`/`DISMISSED`, o case é terminal e nova denúncia abre outro case.
- **A fila e os snapshots são exclusivos de ADMIN persistido** (`AdminReportServiceImpl`): a role é
  carregada de `UserRepository` em cada leitura/escrita. Transições permitidas são `OPEN -> IN_REVIEW`
  e `IN_REVIEW -> RESOLVED|DISMISSED`; notas internas têm até 2.000 caracteres e nunca aparecem ao
  reporter. Não existe endpoint para consultar o próprio histórico de denúncias nem enforcement automático.
- **Fechamento, exclusão e retenção** (`ReportNotificationServiceImpl`,
  `ReportReporterDeletionServiceImpl`, `ReportCleanupServiceImpl`): fechar cria uma notificação não
  agregada por submission, com mensagem distinta de resolvida/dispensada e sem notas. Excluir a conta
  remove suas submissions e cases que ficam vazios na mesma transação da exclusão da conta. A limpeza
  adquire, em ordem determinística, os mesmos advisory locks dos alvos com cases ativos antes de apagar
  submissions; assim, um novo reporte do mesmo alvo não é apagado pela limpeza concorrente. O índice
  `idx_report_submissions_reporter_id` (V78) evita varredura completa nessa exclusão. Snapshots dos cases
  terminais são apagados em lotes de até 500 após 90 dias.

## Importação de histórico

- **O parser de template Picks v1 valida o documento fechado sem resolver mídia** (`PicksTemplateJsonParser.parse`):
  `schemaVersion` ausente equivale a 1, chaves desconhecidas/duplicadas e JSON trailing são rejeitados;
  somente MOVIE/SERIES/EPISODE/PERSON são categorias. `nominees` ausente cria categoria OPEN, enquanto
  null/lista vazia é inválido. O par ISO de elegibilidade deve estar completo e ordenado (`start <= end`),
  regra sem equivalente entre campos no JSON Schema 2020-12 e aplicada pelo parser Java. Objetos tipados
  validam apenas identidade/coordenadas e limites, sem chamadas TMDB. Erros de JSON/stream são registrados
  no nível DEBUG do servidor e retornam mensagem genérica ao cliente.
- **Expansão de histórico Letterboxd SERIES é preparada antes da prévia** (`LetterboxdHistoryNormalizer`,
  `LetterboxdSeriesExpansionPreparer`): só roda quando o usuário selecionou histórico, nunca em upload
  apenas de listas/watchlist. Exige calendário completo e considera temporadas regulares com coordenadas
  positivas lançadas até a data UTC da importação. Usa somente `Watched Date`/`watchedOn` como data assistida;
  a coluna Letterboxd `Date` é a data de registro e não vira data de visualização. A data assistida do pai
  só é copiada a um episódio se não for anterior ao lançamento. O conjunto e as passadas/candidatos são
  persistidos como `ImportItem` filhos antes de exibir a prévia; reenvios de uma origem aplicada não ampliam
  o conjunto. Falta/incompletude do calendário, expansão vazia e volume acima da quota de 500.000 registros
  ficam como issues visíveis, sem truncar episódios.
- **O plano preparado vincula o alvo e a data assistida do pai** (`ImportPreviewServiceImpl`): depois
  de `EXPANSION_PREPARED`, `ResolveTarget` e edição de `WATCHED_DATE` são recusados; alterar a série ou a
  data depois da prévia misturaria os filhos já materializados com outro plano. A review do pai ainda pode
  ser editada porque seu texto não é copiado aos episódios. `AssignPass` é feito por episódio, não no pai.
- **A prévia expõe a precisão da data de cada evento** (`ImportPreviewServiceImpl.previewWatchDate`):
  `ImportPreviewItemDTO` fornece `watchedDate` e `datePrecision` (`DAY`, `TIMESTAMP` ou `UNKNOWN`) para
  eventos do diário. Episódios posteriores à data assistida ficam sem data e aparecem como `UNKNOWN`; o
  DTO não expõe o payload bruto do parser.
- **O pai só termina depois dos filhos e da opinião** (`LetterboxdSeriesExpansionApplier.onChildTerminal`):
  cada filho usa a transação A7 e o ledger C4. Reviews e ratings do pai são restaurados em SERIES com
  `HistoricalViewingEvidence` construída dos vínculos persistidos, depois que todos os filhos terminam na
  mesma passada. O `scopeHash` usa o mesmo prefixo `sha256:` e os mesmos bytes canônicos que
  `CalendarCompletionScopeLoader`, exigidos pelo verifier B4. Se a review já fornece o mesmo score da
  avaliação atual, C5 não chama `restoreInitial`; uma avaliação atual isolada só é restaurada após o
  verifier provar escopo completo. Evidência incompleta pausa o pai antes de gravar review/rating. Se as
  passadas divergirem, o job fica `READY`, o pai e seu vínculo permanecem pendentes e
  nenhuma opinião é restaurada; somente `SkipItem` explícito no pai pode encerrar esse vínculo como
  `SKIPPED`, mantendo os eventos de episódio já aplicados. Um filho pulado também exige a conclusão explícita
  do pai como `SKIPPED`.
- **Conflito de passada passa pela prévia por filho** (`LetterboxdSeriesExpansionPlanner`,
  `WatchEventImportApplier`): correspondências manuais/de outra plataforma apresentam candidatos antes do
  commit. `AssignPass` para uma passada existente preserva `linkExistingOnly` e vincula sem duplicar o
  `DiaryEntry`; episódios podem permanecer em passadas diferentes. Se houver review/nota no pai e as passadas
  divergirem, a opinião não é restaurada e o pai/job ficam pendentes até `SkipItem` explícito no pai. Se o
  pai não tiver opinião, a divergência não exige esse descarte artificial. Um filho pulado ainda exige
  encerramento explícito do pai porque a expansão não comprova todos os eventos.
- **Tags de cinema são correspondências integrais** (`TheaterTagMatcher`,
  `WatchEventImportApplier.parse`): normalização Unicode NFKC, caixa e espaços é aplicada antes de comparar
  com a lista completa de tags fornecida para PT/EN/ES/FR/DE/IT/JA/KO/ZH/PL/TR. Não há correspondência por
  substring; somente MOVIE pode receber `watchedInTheater=true`, e o fluxo de vínculo a um evento existente
  não apaga um valor `true` já persistido.
- **Notas e reviews Trakt preservam a precedência histórica** (`ImportedOpinionPlanner`, `OpinionImportApplier`, `HistoricalOpinionRestoreServiceImpl`): avaliações Trakt usam a escala 1–10. Um rating isolado cria somente o rating inicial depois de evidência completa e nunca substitui um rating local; review textual mantém nota/data da publicação, e apenas uma review cronologicamente mais recente atualiza `ContentRating`. Uma chave de origem já consumida ignora a entrada inteira, mesmo se o export posterior trouxer texto ou score diferentes.
- **A preparação da importação revalida calendários sem comprovação** (`WatchScopeSnapshotPreparer`, `ImportWorker.prepareWatchScopeSnapshots`): se o calendário inicial contém episódios mas a leitura persistida não confirma o escopo completo, a preparação tenta uma consulta nova ao TMDB. Só um calendário completo e vigente serve como evidência. O worker reaproveita cada escopo durante a execução e prepara a série antes das temporadas no mesmo lote. Uma consulta remota que comprova o escopo atualiza o calendário local, quando possível. A preparação relê a versão persistida depois de sincronizar e só reutiliza uma temporada local completa e vigente. Os resultados são salvos em lotes de até 20 para renovar a reserva do job durante a preparação.
- **Resumos Trakt parciais não são conclusões** (`WatchedSummaryImportApplier`, `ImportedWatchAssertionRepository`): `plays` e `aired_episodes` não são convertidos em visualizações. A assertion desconhecida pode bloquear a inclusão em watchlist, mas não aparece no diário como filme/série concluído. Rating sem eventos suficientes é preservado em `ImportDeferredRecord`.
- **Manifesto e destino de lista têm identidades diferentes** (`ImportListWriterImpl.operationKey`, `ImportListWriterImpl.apply`): a identidade persistente da origem aponta para um único `UserList`; o hash do manifesto identifica cada operação. ZIP idêntico é ignorado; manifesto novo reutiliza a lista e acrescenta somente membros novos, preservando nome, descrição, notas e posições existentes. Listas selecionadas são públicas, inclusive quando vazias; o agregado e todos os itens novos confirmam na mesma transação.
- **Membros de lista usam identidade estável por lista e conteúdo** (`ImportListWriterImpl.memberKey`, `UserListItemServiceImpl.appendImportedItems`): posição/rank define a ordem de novos itens, mas a identidade do vínculo usa a referência canônica do conteúdo para sobreviver a reordenações. Duplicatas na mesma origem são ignoradas; membros já presentes na lista não são atualizados. `DESCRIPTION` de lista/item respeita 400 caracteres e `TITLE` de lista 255; a prévia expõe trechos com tamanho completo/sinalizador e permite corrigir valores longos sem truncar o original.
- **Watchlist importada só acrescenta filmes/séries elegíveis** (`ImportWatchlistWriterImpl`, `WatchlistEntryServiceImpl.appendImportedEntries`, `ContentWatchEligibilityServiceImpl`): inserções são globais ao fim da ordem e revalidam duplicatas/assistidos sob `UserContentMutationLock` e lock consultivo. O lote verifica evidência de diário e `ImportedWatchAssertion` em consultas agrupadas; registros marcados como assistidos na origem também são ignorados. Temporada/episódio não vira série automaticamente.
- **Exclusão local de membro importado impede ressurreição** (`UserListItemServiceImpl.deleteAndCloseGap`, `WatchlistEntryServiceImpl.deleteAndCloseGap`, `ImportLedger.markDeletedByTarget`): apagar um item importado transforma o vínculo de origem em `TOMBSTONE`; reimportar o mesmo arquivo não o recria. Apagar a lista também tombstoneia o vínculo de identidade `USER_LIST`.
- **Manifesto e destino de lista têm identidades diferentes** (`ImportListWriterImpl.operationKey`, `ImportListWriterImpl.apply`): a identidade persistente da origem aponta para um único `UserList`; o hash do manifesto identifica cada operação. ZIP idêntico é ignorado; manifesto novo reutiliza a lista e acrescenta somente membros novos, preservando nome, descrição, notas e posições existentes. Listas selecionadas são públicas, inclusive quando vazias; o agregado e todos os itens novos confirmam na mesma transação.
- **Membros de lista usam identidade estável por lista e conteúdo** (`ImportListWriterImpl.memberKey`, `UserListItemServiceImpl.appendImportedItems`): posição/rank define a ordem de novos itens, mas a identidade do vínculo usa a referência canônica do conteúdo para sobreviver a reordenações. Duplicatas na mesma origem são ignoradas; membros já presentes na lista não são atualizados. `DESCRIPTION` de lista/item respeita 400 caracteres e `TITLE` de lista 255; a prévia permite corrigir valores longos sem truncamento.
- **Watchlist importada só acrescenta filmes/séries elegíveis** (`ImportWatchlistWriterImpl`, `WatchlistEntryServiceImpl.appendImportedEntries`, `ContentWatchEligibilityServiceImpl`): inserções são globais ao fim da ordem e revalidam duplicatas/assistidos sob `UserContentMutationLock` e lock consultivo. O lote verifica evidência de diário e `ImportedWatchAssertion` em consultas agrupadas; registros marcados como assistidos na origem também são ignorados. Temporada/episódio não vira série automaticamente.
- **Exclusão local de membro importado impede ressurreição** (`UserListItemServiceImpl.deleteAndCloseGap`, `WatchlistEntryServiceImpl.deleteAndCloseGap`, `ImportLedger.markDeletedByTarget`): apagar um item importado transforma o vínculo de origem em `TOMBSTONE`; reimportar o mesmo arquivo não o recria. Apagar a lista também tombstoneia o vínculo de identidade `USER_LIST`.

- **Agrupamento e paginação da view do diário** (`DiaryViewServiceImpl.getGroupedView`, `DiaryViewGroupingSql.cte`): `grouped=true` forma sequências contíguas por série, passada e data efetiva. Filmes interrompem; datas ausentes usam criação do evento/âncora. Para `hasReview` diferente de true, o cursor limita cada resposta a 30 linhas e 300 itens representados (eventos + conclusões derivadas). Grupos nunca são partidos: se o próximo grupo não cabe, começa inteiro na próxima página; um grupo da mesma série com mais de 300 itens é retornado inteiro, sozinho se necessário. Episódios, temporadas e suas contagens vêm dos eventos reais; `seasonEpisodeCounts` informa os episódios assistidos por temporada, inclusive temporadas parciais. Conclusões contam no orçamento, mas não duplicam `episodeCount` ou as contagens por temporada. O front carrega por lote somente os IDs dos membros retornados; filtros, cursor e ordenação são vinculados para impedir uso com parâmetros diferentes. `hasReview=true` preserva o formato paginado não agrupado. Resumos mantêm backdrop em lote, singleton mantém forma/opiniões originais, e autorização de perfil/bloqueios antecede as consultas.
