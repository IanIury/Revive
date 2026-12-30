# Auditoria Técnica de Código e Prontidão de API (Pré-v1.0) — ReviveMod

> **Escopo:** Revisão somente leitura completa dos módulos `:common` e `:neoforge-1.21.1` após a conclusão da **Fase 6B** (162/162 testes unitários passando, 0 imports de Minecraft/NeoForge no `:common`).
> **Objetivo:** Identificar dívidas técnicas, riscos de estabilidade em servidor dedicado, pontos frágeis de portabilidade (MC 1.21.4+ / 1.22+) e definir exatamente o que precisa ser refinado para que futuros mods dependentes de **Médico (RP)** e **Investigação/Enigmas (RP)** operem **100% via API pública, sem Mixins no ReviveMod**.

---

## 1. Auditoria Geral do Código Atual (Qualidade, Estabilidade e Portabilidade)

### 1.1 Fronteira `:common` vs `:neoforge-1.21.1`
- **Status atual:** **Excelente (100% íntegra).** Verificação estática confirma **0 ocorrências** de `net.minecraft.*` ou `net.neoforged.*` em `common/src/`. Toda matemática de queda, hitbox, rig articulado, escalas, carry, decomposição, forense, merger de ressurreição, sinalizador e catálogo de configuração é Kotlin puro testado via JUnit 5.
- **Lacuna de abstração identificada:** O barramento de eventos e hooks extensíveis está fragmentado entre dois lados (`CommonTraumaApi` + `CommonForensicsRegistry` no `:common` vs `ReviveTraumaApi` + `ReviveForensicsApi` + `ReviveModApi` + `ReviveCorpseApi` no `:neoforge-1.21.1`). Falta uma fachada única de descoberta (`ReviveApiEntrypoint` / pacote `org.ian.revivemod.api`) e eventos tipados no barramento do NeoForge (`FORGE_BUS`).

### 1.2 Código Morto / Legado e Duplicações

| Item | Localização | Situação Atual | Recomendação |
| :--- | :--- | :--- | :--- |
| **Escalada legada (Fase 2)** | `common/.../state/ClimbController.kt`, `neoforge/.../network/ClimbCompletePayload.kt` | Coexiste com o novo `LedgeClimbController` + `SyncLedgeClimbPayload` (3 fases + `CRAMPED`). Parte da validação em `ReviveEventHandler` ainda referencia `ClimbController.canClimb`. | Consolidar `canClimb` em `LedgeClimbController` e remover `ClimbController` + `ClimbCompletePayload` na limpeza pré-v1.0. |
| **Scroll legado do Cadáver** | `common/.../corpse/CorpseScrollWindow.kt`, `neoforge/.../network/CorpseScrollPayload.kt` | Com a nova GUI estruturada da Fase 5.95 (`CorpseFixedSlot` + abas fixas Main/Hotbar/Extras + gaveta Curios), `applyScrollRowOffset` virou um no-op. | Remover `CorpseScrollWindow` e `CorpseScrollPayload` ao congelar o protocolo de rede v1.0. |
| **Trauma único legado** | `common/.../model/TraumaState.kt` e campo `trauma` em `PlayerReviveState` | Mantido apenas como projeção primária (`activeTraumas.toPrimaryTraumaState()`) para compatibilidade retroativa. | Marcar `@Deprecated` e manter somente projeção computada (`val primaryTrauma get() = ...`) para eliminar redundância de serialização em NBT/rede. |
| **Rig legado pré-articulado** | `common/.../animation/ProceduralPoseCalculator.kt` vs `animation/rig/ArticulatedPoseSynthesizer.kt` | Verificar se algum método antigo de `ProceduralPoseCalculator` não é mais chamado após a ponte CPM usar `ArticulatedPoseSynthesizer`. | Unificar em `animation/rig/` e remover código não referenciado. |
| **Configs legadas de decomposição** | `corpseDespawnMinutes` e `corpseFullDecompositionMinutes` em `ReviveConfigData` | Substituídas pelo ciclo em dias do Minecraft (`corpseFullDecompositionDays`, `emptyCorpseDespawnAfterSkeletonDays`). | Depreciar ou remover antes do v1.0 para evitar confusão de admins no arquivo TOML. |
| **Duplicação de metadados de Config (4 lugares)** | `ReviveConfigData`, `ReviveServerConfig`, `ReviveCodecs` (`REVIVE_CONFIG_DATA_STREAM_CODEC`) e `ConfigCatalog` | Cada nova config exige edição manual sincronizada em 4 arquivos distintos. Se a ordem de leitura/escrita em `ReviveCodecs` divergir por 1 campo, causa corrupção silenciosa no pacote. | Gerar/unificar a serialização da config sobre um mapa chave-valor tipado usando `ConfigCatalog` (ou `Codec` estruturado) para eliminar erro posicional manual. |

### 1.3 Riscos de Crash em Servidor Dedicado (`Dist.DEDICATED_SERVER`) e Vazamento de Memória

1. **Referências a classes client-only fora do pacote `client/` (Risco Alto):**
   - `neoforge-1.21.1/.../compat/CpmCompat.kt` está em `compat/` (fora de `client/`) e importa diretamente `net.minecraft.client.player.AbstractClientPlayer`. Hoje só é invocado por classes `client/`, mas se qualquer código compartilhado tocar `CpmCompat`, causará `NoClassDefFoundError` em servidor dedicado. **Ação:** mover para `client/compat/CpmCompat.kt`.
   - `neoforge-1.21.1/.../item/MedicalManualItem.kt` importa `ClientScreenOpener` (que importa `net.minecraft.client.Minecraft`) e chama dentro de `if (level.isClientSide)`. Em JVMs com verificação agressiva de bytecode, manter a chamada indireta via interface `ClientBridge` registrada somente em `ReviveClientSetup.init()` elimina 100% do risco.
   - `neoforge-1.21.1/.../network/ReviveNetwork.kt` mistura handlers `Client` e `Server` na mesma classe (importando `ClientReviveStateCache` e chamando `ClientScreenOpener`). Embora `ClientReviveStateCache` não importe classes de `net.minecraft.client.*`, separar `ClientPacketHandlers` em `client/network/` (registrado apenas quando `FMLEnvironment.dist.isClient` ou chamado via lambda isolada) é a prática padrão recomendada pelo NeoForge.
   - `neoforge-1.21.1/.../item/ReviveArtifactItem.kt` lê `ClientReviveStateCache.syncedConfig` dentro de `appendHoverText`. Apesar de `appendHoverText` só rodar no cliente em uso normal, mods de indexação/servidor (ex.: JEI/EMI server-side ou utilitários de tooltip) podem invocar `appendHoverText` em servidor; proteger com `if (FMLEnvironment.dist.isClient)` evita leitura stale/incorreta.

2. **Vazamento de Mapas em Memória em Servidores de Longa Duração (Risco Médio):**
   - `ReviveEventHandler.climbGraceUntilTick`: adiciona entradas por UUID durante escaladas, mas **não remove** o UUID em `onPlayerLoggedOut`. Em servidores com milhares de jogadores únicos, cresce indefinidamente.
   - `PlayerCorpseEntityRenderer.resolvedProfiles` / `pendingProfileLookups` e `OfflineDownedEntityRenderer.resolvedProfiles` / `pendingProfileLookups`: caches `ConcurrentHashMap` sem teto de tamanho (eviction). Em servidores de RP com centenas de jogadores/NPCs, devem ter limite (ex.: LRU de 256 perfis) e limpeza ao desconectar.
   - `ArticulatedPlayerRigRenderer.smoothedPoses`: tem sweep por TTL de 5s (`STALE_POSE_TTL_NANOS`), o que é bom, mas `CorpseSkinCache` gera `DynamicTexture`s na GPU por `(ownerUuid, DecompositionStage)` — verificar se `CorpseSkinCache` tem limite máximo de texturas ativas ou libera texturas quando um cadáver sai de cena (`EntityLeaveLevelEvent`) para evitar acúmulo de VRAM em servidores lotados.

3. **Gargalos de Tick, Rede e Renderização:**
   - **Banda de rede periódica:** `ReviveEventHandler.onPlayerTickPost` envia o `SyncPlayerReviveStatePayload` completo a cada 20 ticks (incluindo `ActiveTraumas`, `DownedIncidentLog`, `DamageLedger` e `EmbeddedProjectiles`) mesmo quando apenas `remainingStageTicks` decrementou. Separar um pacote leve `SyncDownedTimerPayload(entityId, remainingTicks, maxTicks, activeTimerReduction)` (16 bytes) para ticks periódicos e enviar o payload completo somente em mudanças estruturais reduzirá o tráfego de rede em **~70–85%** em guerras/dungeons com muitos caídos.
   - **`ArtifactOffhandHandler.syncPlayerOffhandArtifact`:** roda a cada 10 ticks iterando sobre todos os 5 artefatos × bônus para todo jogador online, mesmo quando `artifactsMode != ALWAYS_ENABLED` ou Curios está instalado! Um `early-return` imediato quando `mode != ALWAYS_ENABLED || curiosLoaded` (após limpar eventuais modificadores uma única vez ao mudar config) zera o custo em servidor.
   - **Alocação por tick em `PlayerCorpseEntity.forensicEvents` / `embeddedProjectiles`:** os getters decodificam `CompoundTag` do `SynchedEntityData` a cada chamada! Como `PlayerCorpseEntityRenderer` acessa `entity.embeddedProjectiles` em **todo frame** (60–144 FPS), ele cria novos objetos `List<EmbeddedProjectile>` e lê NBT dezenas de vezes por segundo por cadáver na tela! **Ação crítica de performance:** cachear a lista decodificada invalidando por hash/versão (igual já fazemos com `cachedResolvableProfile`!).

### 1.4 Pontos Frágeis de Mixins e Portabilidade (MC 1.21.4+ / 1.22+)

| Mixin | Alvo Atual | Risco de Quebra / Conflito | Mitigação Recomendada |
| :--- | :--- | :--- | :--- |
| **`PlayerRendererMixin`** | `PlayerRenderer#render` e `#setupRotations` | **CRÍTICO (MC 1.21.2+ / 1.21.4+):** A Mojang refatorou todo `EntityRenderer` para `EntityRenderState` (`PlayerRenderState`), removendo o parâmetro `AbstractClientPlayer` de `render()` e `setupRotations()`! | Manter `ArticulatedPlayerRigRenderer` recebendo um DTO puro (`RigRenderSnapshot`) já separado da entidade `Player` — assim o porte para 1.21.4+ exigirá apenas adaptar `extractRenderState(...)`! |
| **`PlayerModelMixin`** | `PlayerModel#setupAnim(LivingEntity, ...)` | **CRÍTICO (MC 1.21.2+):** `setupAnim` passou a receber `PlayerRenderState` em vez de `LivingEntity`. | Idem acima: manter a lógica 100% em `ArticulatedPoseSynthesizer` (`:common`). |
| **`ServerPlayerDeathMessageMixin`** | `@Redirect` em `ServerPlayer#die` -> `GameRules#getBoolean` | **ALTO (Compatibilidade 1.21.1):** `@Redirect` é exclusivo — se outro mod de morte/chat também redirecionar `GameRules#getBoolean` em `ServerPlayer#die`, causa **crash no boot**! | Substituir `@Redirect` por `@WrapOperation` do **MixinExtras** (já embutido no NeoForge 1.21.1), que encadeia perfeitamente com outros mods! |
| **`EntityMixin`** | `Entity#makeBoundingBox()` e `Entity#push(Entity)` | **BAIXO–MÉDIO:** Assinaturas estáveis há muitas versões; porém `makeBoundingBox` é chamado em altíssima frequência no servidor. | Manter guarda ultra-rápida (evitar `hasData` + alocação desnecessária quando jogador está `ALIVE`; checar cache booleano leve se necessário). |
| **`LivingEntityPushMixin`** | `pushEntities`, `doPush`, `isPushable` | **BAIXO:** Estável, mas `DownedPhysicsHelper.isInActiveReviveSession` deve ser `O(1)` via `HashSet` de IDs ativos em vez de percorrer mapas. | Manter `Set<UUID>` indexado em `ServerReviveService` / `ClientReviveStateCache`. |
| **`CameraMixin`** | `Camera#setup(...)` | **MÉDIO:** Assinatura pode ganhar parâmetros em futuras versões; avaliar se `ViewportEvent.ComputeCameraAngles` / futuro evento de posição de câmera do NeoForge substitui. | Isolar toda a matemática em `DownedCameraCalculator` (`:common`) — já feito! |
| **`ChannelAudioMixin`** | `com.mojang.blaze3d.audio.Channel#play/stop` | **MÉDIO:** `@Shadow @Final private int source` acessa campo interno do LWJGL/OpenAL. | Já tem `require = 0` implícito? **Não!** `revivemod.mixins.json` tem `"defaultRequire": 1`. Marcar `require = 0` neste Mixin para degradação graciosa se um mod de áudio substituir `Channel`. |

---

## 2. Prontidão de API para o Futuro Mod de Médico (RP)

### O que já temos pronto hoje
- `ReviveAttributes` (12 atributos sincronizados em `Player`, incluindo `revive_speed_multiplier`, `revived_speed_multiplier`, `treatment_efficacy_multiplier`, `trauma_resistance`, `trauma_duration_multiplier`, `downed_timer_resistance`).
- `ReviveTraumaApi` (registro dinâmico de `TraumaDefinition` com `requiresSpecialistTreatment`, `addOrStackTrauma`, `removeTrauma`, `clearTraumas` e `registerTreatmentValidator`).
- `ReviveModApi` (`getState`, `getStage`, `isDowned`, `advanceReviveProgress`, `revivePlayer`, `setDownedStage`).
- `ReviveCorpseApi.resurrectPlayerFromCorpse(corpse, target, force)` com `ResurrectionInventoryMerger` preservando slots exatos + Curios sem sobrescrever itens do Spectator.

### Lacunas Críticas (O que falta para o Mod de Médico funcionar SEM Mixins)

1. **Traumas Avançados, Crônicos e Comportamento Customizado (`TraumaBehavior`):**
   - Hoje `TraumaDefinition` suporta apenas modificadores estáticos em `TraumaModifierProfile` (6 atributos fixos) e cura linear por ticks (`remainingRecoveryTicks`).
   - **Problema:** Um mod de Médico precisará de traumas **crônicos** (não curam sozinhos com o tempo — `passiveRecoveryRate = 0.0`), traumas que **pioram** se não tratados (ex.: infecção / hemorragia interna que evolui de `LIGHT -> MEDIUM -> SEVERE` ou causa dano periódico), traumas com **estágios clínicos próprios** (ex.: *Hemorragia Ativa* -> *Estancada* -> *Suturada*), e efeitos visuais/sonoros ou `MobEffect`s customizados por trauma.
   - **Solução necessária:** Adicionar em `TraumaDefinition` campos `passiveRecoveryMultiplier: Double = 1.0`, `curableByBedSleep: Boolean = true`, `metadataDefaults: Map<String, String>` e um `TraumaBehavior` (no adaptador NeoForge) com `onServerTick(player, entry)`, `onApply(...)`, `onRemove(...)`, e `collectAttributeModifiers(player, entry, intensity)` para atributos arbitrários (incluindo de outros mods!).

2. **Tratamentos Abertos e Contexto de Profissão/Equipamento (`MedicalTreatmentContext`):**
   - Hoje `TraumaTreatmentType` é um **`enum` fechado** (`MILK`, `HONEY`, `HEALING_POTION`, etc.) e `TraumaTreatmentValidator.canTreat(patientId, healerId, trauma, treatment)` recebe apenas `UUID`s — não passa o `ServerPlayer`, o `ItemStack` usado (ex.: *Kit de Sutura*, *Desfibrilador*, *Tala Cirúrgica*), nem o bloco/aparelho médico (ex.: *Cama Hospitalar*, *Monitor de Sinais Vitais*)!
   - Além disso, hoje `TraumaEventHandler` só dispara cura por itens consumíveis do próprio jogador (`LivingEntityUseItemEvent.Finish`) e não tem um método público `applyTreatment(patient, healer, treatmentId, amount, context)` na `ReviveTraumaApi`!
   - **Solução necessária:**
     - Trocar/expandir `TraumaTreatmentType` para `treatmentId: ResourceLocation` (ex.: `revivemod:milk`, `medicmod:suture_kit`, `medicmod:hospital_bed`).
     - Expor `ReviveTraumaApi.applyTreatment(context: MedicalTreatmentContext): TreatmentResult` para que o mod de Médico possa aplicar curas **em outro jogador** (clicar com bandagem/seringa em um paciente), validar profissão/permissão do `healer`, checar aparelhos próximos e disparar eventos canceláveis.
     - Expor uma interface `HospitalBedProvider` / hook de `bedRestMultiplier` por jogador para que uma **Cama Hospitalar** ou **Sala Cirúrgica** conceda bônus maiores (ex.: `12x` + cura de traumas especialistas) sem precisar reescrever o tick do ReviveMod.

3. **Hooks Procedimentais de Ressurreição e Viabilidade Biológica (`PlayerCorpseEntity` + GM3):**
   - Hoje `ReviveCorpseApi.resurrectPlayerFromCorpse` executa instantaneamente com checagem fixa (`decomposition < maxResurrectDecomposition`).
   - **Problema:** O mod de Médico precisará de:
     - **Viabilidade customizada:** ex., um corpo refrigerado em *Câmara Criogênica* ou tratado com *Conservante* congela ou desacelera `corpseAgeTicks` / decomposição! Hoje `PlayerCorpseEntity.tick()` sempre incrementa `corpseAgeTicks++` sem consultar nenhum hook.
     - **Procedimento contínuo / Minigame cirúrgico:** travar/reservar um cadáver durante um procedimento de desfibrilação ou cirurgia (evitando que outro jogador pegue no colo ou saqueie no meio), exibir progresso e consultar validadores externos antes de concluir.
     - **Interceptação do resultado:** escolher quais traumas pós-ressurreição o paciente acorda tendo (ex.: *Choque Pós-Ressurreição* + `SEVERE` ou `LIGHT` conforme qualidade da cirurgia).

4. **Eventos no Barramento do NeoForge (`FORGE_BUS`) — Hoje inexistentes!**
   - Atualmente o ReviveMod **não publica nenhum `Event` próprio** no `NeoForge.EVENT_BUS`!
   - Um mod de Médico precisa reagir (e opcionalmente cancelar ou alterar parâmetros) a:
     - `PlayerDownedEvent.Pre` / `Post` (cancelar queda via desfibrilador automático, alterar estágio inicial ou vida).
     - `DownedStageEscalatedEvent.Pre` / `Post` (interromper agravamento por estabilização médica/aparelho).
     - `DownedTimerTickEvent` (modificar dinamicamente a velocidade do timer por monitor/soro/medicação sem poluir atributos permanentes).
     - `ReviveStartEvent` (cancelar se exigir equipamento médico no `SEVERE`!) e `ReviveTickEvent` (alterar velocidade de revive, exigir minigame cirúrgico no `SEVERE`, ou exibir sinais vitais no monitor).
     - `ReviveCompleteEvent` (interceptar vida restaurada e traumas).
     - `TraumaAppliedEvent.Pre` / `Post` e `TraumaTreatedEvent.Pre` / `Post`.
     - `CorpseResurrectEvent.Pre` / `Post` (cancelar se faltar aparelho/permissão de Médico, customizar estágio inicial e traumas).

---

## 3. Prontidão de API para o Futuro Mod de Investigação e Enigmas (RP)

### O que já temos pronto hoje
- `ForensicsSystem` (`:common`): `ForensicWeaponClass` (11 classes), `ForensicDetailLevel` (`FULL`, `FORENSIC_ANONYMOUS` com `?`, `NONE`), `AutopsyReportBuilder` com degradação em 3 faixas (`0–49%`, `50–74%`, `75–100%`), `EmbeddedProjectile` (flechas cravadas nos ossos) e `ReviveForensicsApi` (`registerDamageClassifier`, `registerEvidenceProvider`).
- `PlayerCorpseEntity` já persiste `forensicEvents`, `primaryWeaponClass`, `incidentLog`, `embeddedProjectiles`, `ownerUuid`, `deathPosture`, `bodyYaw` e `corpseAgeTicks`.

### Lacunas Críticas (O que falta para Investigação Criminal e Enigmas de RP SEM Mixins)

1. **Armazenamento Extensível de Evidências no Cadáver e no Estado Caído (NBT + Sync Sob Demanda):**
   - Hoje `PlayerCorpseEntity` só guarda `forensicEvents`, `primaryWeaponClass`, `deathCauseSummary` e `embeddedProjectiles`. Não existe um mapa/tag extensível (`forensicAttachments` / `customEvidenceTag: CompoundTag`) no `PlayerCorpseEntity` nem no `PlayerReviveState`!
   - **Problema:** Um mod de Investigação precisa gravar no corpo dados como: *hora exata do óbito (timestamp de mundo)*, *tipo de veneno/magia específica*, *DNA/assinatura do assassino*, *se o corpo foi movido do local original do crime (`originalDeathPos` vs `currentPos`!)*, *impressões digitais* ou *pistas narrativas escritas por um Admin*.
   - **Solução necessária:**
     - Persistir `originalDeathPos` (Vec3 + dimensão) e `deathWorldTime` nativamente no `PlayerCorpseEntity`, além de um `customEvidence: CompoundTag` (namespace por modId, ex.: `investigationmod:clues`) salvo em NBT!
     - **Atenção de performance:** NÃO colocar `customEvidence` pesado no `SynchedEntityData` (que sincroniza para todos no raio de visão). Enviar via pacote sob demanda (`SyncCorpseForensicsPayload`) somente quando um jogador abre o cadáver ou usa uma ferramenta forense!

2. **Causas Customizadas Além do Enum Fechado + Perícia do Investigador (`AutopsyInspectionContext`):**
   - `ForensicWeaponClass` é um `enum` fechado. Se um mod de magia ou investigação quiser adicionar `"Maldição Necrótica"`, `"Asfixia por Gás"` ou `"Veneno de Cicuta"`, hoje só consegue forçar para `MAGIC_ARCANE` ou `TOXIC_POISON` e adicionar texto solto em `AutopsyEvidenceProvider`.
   - Além disso, `AutopsyEvidenceProvider.provideEvidence(corpse, detailLevel)` **não recebe quem está examinando o cadáver (`inspector: Player`) nem com qual ferramenta**!
   - **Problema:** Em servidores de RP, um jogador comum olhando o cadáver vê o nível básico (`FORENSIC_ANONYMOUS` ou degradado), enquanto um **Detetive usando Lupa ou Kit Forense** deveria desbloquear camadas adicionais (ex.: hora estimada da morte, ângulo da flecha, traço mágico residual, se o corpo foi arrastado)!
   - **Solução necessária:**
     - Adicionar `customCauseId: String?` e `customCauseLangKey: String?` em `ForensicEventRecord`.
     - Passar `AutopsyInspectionContext(inspector: Player, heldTool: ItemStack, corpse: PlayerCorpseEntity, baseDetailLevel: ForensicDetailLevel, decompositionProgress: Double)` nos hooks de autópsia, permitindo inclusive que o mod de Investigação **eleve ou filtre** o relatório exibido na `CorpseInventoryScreen` (ou substitua/estenda a aba de autópsia)!

3. **API e Ferramentas de Cena de Crime para Admins de RP (`ReviveCorpseSceneApi`):**
   - Hoje `PlayerCorpseEntity` só nasce via `ServerCorpseService.onLivingDropsLowest` quando um jogador real morre.
   - **Problema:** Admins de RP e mods de Enigmas precisam criar **cenas de crime cenográficas** (cadáveres de NPCs ou personagens de lore com skin específica, postura específica, decomposição travada em 60%, 2 flechas cravadas nas costas, inventário de pistas/diário, causa da morte forjada/editada e pistas ocultas)!
   - **Solução necessária:** Expor `ReviveCorpseSceneApi` com:
     - `spawnStagedCorpse(level, pos, spec: StagedCorpseSpec): PlayerCorpseEntity` (aceita `GameProfile`/skin, postura, yaw, escala, decomposição inicial, `freezeDecomposition: Boolean`, `preventDespawn: Boolean`, itens/diários, `forensicEvents` customizados, `embeddedProjectiles` e `customEvidence`).
     - `editCorpseForensics(corpse, mutator)` para alterar/forjar/ocultar pistas, congelar decomposição ou mover o corpo sem quebrar `CorpseRegistrySavedData`.

4. **Eventos de Cena de Crime no Mundo (`CrimeSceneEvents`):**
   - Para gerar automaticamente **poças de sangue, rastros de arrasto (Back Crawl / Prone), pegadas sangrentas ao carregar no colo/costas, marcas de impacto de queda e cinzas de dissolução**, o mod de Investigação não deve precisar de Mixins em `ReviveEventHandler` ou `ServerCarryService`.
   - **Solução necessária:** Disparar eventos leves (com throttling/intervalo configurável para eventos de movimento) no `FORGE_BUS`:
     - `PlayerDownedEvent.Post` (com `fallDirection`, `hitRegion`, `weaponClass`, `attacker`, `pos`).
     - `DownedMovementTraceEvent` (disparado ao se deslocar ≥ 0.75 blocos arrastando-se em `SUPINE`/`PRONE` ou escalando, informando `stage`, `posture`, `fromPos`, `toPos`).
     - `CarryStateChangedEvent` (`STARTED`, `MODE_SWAPPED`, `DROPPED`, `THROWN` — com `carrier`, `carried`, `mode`, `pos`).
     - `CorpseSpawnedEvent` (permite gravar pistas iniciais na hora da morte) e `CorpseDissolvingEvent` (antes do despawn em poeira, para preservar evidências ou deixar resíduo no chão).

---

## 4. Plano de Ação Priorizado (Antes de Congelar a API v1.0)

### 4.1 Tabela de Prioridades

| Prioridade | Item / Refatoração | Módulo | Esforço | Impacto |
| :--- | :--- | :--- | :--- | :--- |
| **CRÍTICO** | Criar **barramento oficial de eventos NeoForge** (`ReviveEvents`: Downed, Escalation, TimerTick, ReviveStart/Tick/Complete, TraumaApply/Treat, Carry, CorpseSpawn/Resurrect/Dissolve) | `:neoforge` | Médio (2–3h) | Desbloqueia **ambos** os mods (Médico e Investigação) com zero Mixins. |
| **CRÍTICO** | Trocar `@Redirect` em `ServerPlayerDeathMessageMixin` por `@WrapOperation` (MixinExtras) + marcar `require = 0` em `ChannelAudioMixin` | `:neoforge` | Baixo (30m) | Evita crash fatal de incompatibilidade com outros mods em servidores modpacks. |
| **CRÍTICO** | Cachear decodificação de `embeddedProjectiles` e `forensicEvents` em `PlayerCorpseEntity` + isolar `CpmCompat` em `client/compat/` e `ClientPacketHandlers` em `client/network/` | `:neoforge` | Baixo (1h) | Elimina alocações por frame na renderização de cadáveres e garante 100% de segurança em servidor dedicado. |
| **ALTO** | Evoluir `ReviveTraumaApi`: `treatmentId: ResourceLocation`, `applyTreatment(MedicalTreatmentContext)`, `TraumaBehavior` (traumas crônicos/progressivos/sintomas customizados) e `HospitalBedProvider` | `:common` + `:neoforge` | Médio (3h) | Base completa para o mod de **Médico (RP)** (cirurgias, profissão, camas hospitalares). |
| **ALTO** | Evoluir `ReviveCorpseApi`: `CorpseViabilityHook` (congelar/desacelerar decomposição), `CorpseResurrectionValidator`, `originalDeathPos`, `deathWorldTime` e `customEvidence: CompoundTag` com sync sob demanda | `:neoforge` | Médio (2–3h) | Base completa para **ressurreição cirúrgica** (Médico) e **autópsia avançada** (Investigação). |
| **ALTO** | Evoluir `ReviveForensicsApi`: `AutopsyInspectionContext` (passando `inspector` + ferramenta/perícia), `customCauseId`/`LangKey` e `ReviveCorpseSceneApi` (`spawnStagedCorpse` para admins de RP) | `:common` + `:neoforge` | Médio (2–3h) | Permite ferramentas forenses (lupa/kit) e criação de cenas de crime cenográficas para enigmas. |
| **MÉDIO** | Pacote delta leve `SyncDownedTimerPayload` (16 bytes) para ticks periódicos + early-return em `ArtifactOffhandHandler` + limpeza de `climbGraceUntilTick` no logout + limite LRU nos caches de `GameProfile` | `:neoforge` | Baixo (1–2h) | Reduz banda de rede em ~75% e elimina vazamento de memória em servidores 24/7. |
| **MÉDIO** | Remover código legado (`ClimbController`, `ClimbCompletePayload`, `CorpseScrollWindow`, `CorpseScrollPayload`, configs em minutos legadas) e centralizar codec de `ReviveConfigData` | `:common` + `:neoforge` | Médio (2h) | Reduz dívida técnica e previne bugs de dessincronização posicional no protocolo. |
| **BAIXO** | Preparar DTO `RigRenderSnapshot` desacoplado de `AbstractClientPlayer` antes do porte para MC 1.21.4+ / 1.22+ | `:neoforge` | Baixo (1h) | Facilita drasticamente a migração para `PlayerRenderState`. |

---

### 4.2 Assinaturas Recomendadas em Kotlin (Alvo da API Pública v1.0)

#### A. Eventos Públicos (`org.ian.revivemod.neoforge.api.event`)

```kotlin
package org.ian.revivemod.neoforge.api.event

import net.minecraft.core.BlockPos
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.item.ItemStack
import net.minecraft.world.phys.Vec3
import net.neoforged.bus.api.Event
import net.neoforged.bus.api.ICancellableEvent
import org.ian.revivemod.common.carry.CarryMode
import org.ian.revivemod.common.forensics.ForensicWeaponClass
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.trauma.ActiveTraumaEntry
import org.ian.revivemod.common.trauma.BodyRegion
import org.ian.revivemod.common.trauma.TraumaSeverity
import org.ian.revivemod.neoforge.entity.PlayerCorpseEntity

sealed class ReviveModEvent : Event()

/** Disparado antes de um dano letal colocar o jogador em estado caído. Cancelável (ex.: desfibrilador automático). */
class PlayerDownedPreEvent(
    val player: ServerPlayer,
    val source: DamageSource,
    var targetStage: DownedStage,
    var entryHealth: Float,
    var weaponClass: ForensicWeaponClass
) : ReviveModEvent(), ICancellableEvent

/** Disparado após o jogador cair (útil para poças de sangue / pistas iniciais de cena de crime). */
class PlayerDownedPostEvent(
    val player: ServerPlayer,
    val source: DamageSource,
    val stage: DownedStage,
    val posture: DownedPosture,
    val hitRegion: BodyRegion,
    val weaponClass: ForensicWeaponClass,
    val position: Vec3
) : ReviveModEvent()

/** Disparado antes de agravar estágio (LIGHT->MEDIUM->SEVERE). Cancelável por aparelhos de estabilização. */
class StageEscalatedPreEvent(
    val player: ServerPlayer,
    val fromStage: DownedStage,
    var toStage: DownedStage,
    val byTimeout: Boolean,
    val source: DamageSource?
) : ReviveModEvent(), ICancellableEvent

/** Permite a aparelhos médicos/medicações alterarem a velocidade do sangramento em tempo real (sem mutar atributos). */
class DownedTimerTickEvent(
    val player: ServerPlayer,
    val stage: DownedStage,
    var speedMultiplier: Double
) : ReviveModEvent()

/** Disparado quando um ajudante tenta iniciar revive (cancelável: ex. exigir kit médico no SEVERE). */
class ReviveStartEvent(
    val target: LivingEntity,
    val helper: ServerPlayer,
    val targetStage: DownedStage
) : ReviveModEvent(), ICancellableEvent

/** Disparado durante o progresso de revive (permite alterar velocidade ou injetar minigame cirúrgico). */
class ReviveTickEvent(
    val target: LivingEntity,
    val helpers: List<ServerPlayer>,
    val targetStage: DownedStage,
    val progress: Double,
    var speedMultiplier: Double
) : ReviveModEvent()

/** Disparado antes de aplicar um trauma pós-revive (permite alterar severidade, região, definição ou cancelar). */
class TraumaAppliedPreEvent(
    val player: ServerPlayer,
    var definitionId: String,
    var severity: TraumaSeverity,
    var region: BodyRegion,
    var durationTicks: Int
) : ReviveModEvent(), ICancellableEvent

/** Disparado ao aplicar um tratamento médico (por item, cama hospitalar ou outro jogador Médico). */
class TraumaTreatedPreEvent(
    val patient: ServerPlayer,
    val healer: ServerPlayer?,
    val trauma: ActiveTraumaEntry,
    val treatmentId: ResourceLocation,
    val toolStack: ItemStack,
    var reductionFraction: Double
) : ReviveModEvent(), ICancellableEvent

/** Disparado antes/depois de ressuscitar um jogador em GM3 para o cadáver. */
class CorpseResurrectPreEvent(
    val corpse: PlayerCorpseEntity,
    val target: ServerPlayer,
    val executor: ServerPlayer?,
    var initialStage: DownedStage,
    var bypassChecks: Boolean
) : ReviveModEvent(), ICancellableEvent

/** Eventos de Cena de Crime (Investigação RP): arrasto, transporte e ciclo de vida do cadáver. */
class DownedMovementTraceEvent(
    val player: ServerPlayer,
    val stage: DownedStage,
    val posture: DownedPosture,
    val fromPos: Vec3,
    val toPos: Vec3
) : ReviveModEvent()

class CarryLifecycleEvent(
    val carrier: ServerPlayer,
    val carried: LivingEntity,
    val action: Action,
    val mode: CarryMode,
    val position: Vec3
) : ReviveModEvent() {
    enum class Action { PICKED_UP, MODE_SWAPPED, DROPPED, THROWN }
}

class CorpseSpawnedEvent(
    val corpse: PlayerCorpseEntity,
    val deadPlayer: ServerPlayer?,
    val isStagedScene: Boolean
) : ReviveModEvent()

class CorpseDissolvingEvent(
    val corpse: PlayerCorpseEntity,
    val reason: String
) : ReviveModEvent()
```

#### B. Extensões Recomendadas nas APIs de Médico e Investigação

```kotlin
// 1. Extensão Médica (Traumas crônicos/customizados + Camas hospitalares + Tratamento em terceiros)
data class MedicalTreatmentContext(
    val patient: ServerPlayer,
    val healer: ServerPlayer? = null,
    val treatmentId: ResourceLocation,
    val toolStack: ItemStack = ItemStack.EMPTY,
    val baseReductionFraction: Double = 0.45,
    val targetRegion: BodyRegion? = null,
    val targetDefinitionId: String? = null,
    val stationPos: BlockPos? = null
)

interface TraumaBehavior {
    fun onServerTick(player: ServerPlayer, entry: ActiveTraumaEntry, gameTime: Long) {}
    fun passiveDecayMultiplier(player: ServerPlayer, entry: ActiveTraumaEntry): Double = 1.0
    fun allowBedSleepCure(player: ServerPlayer, entry: ActiveTraumaEntry): Boolean = true
}

fun interface HospitalBedMultiplierProvider {
    /** Retorna multiplicador customizado de recuperação (ex.: 12.0 em cama hospitalar), ou null para padrão. */
    fun getBedRecoveryMultiplier(player: ServerPlayer, bedPos: BlockPos): Double?
}

// 2. Extensão de Viabilidade & Cena de Crime para Cadáveres (Médico + Investigação + Admins RP)
fun interface CorpseDecompositionRateProvider {
    /** Retorna fator de taxa de decomposição (0.0 = criogenia/congelado, 0.2 = refrigerado, 1.0 = normal). */
    fun getDecompositionRateMultiplier(corpse: PlayerCorpseEntity): Double
}

data class AutopsyInspectionContext(
    val inspector: ServerPlayer,
    val corpse: PlayerCorpseEntity,
    val toolStack: ItemStack,
    val serverDetailLevel: org.ian.revivemod.common.forensics.ForensicDetailLevel,
    val decompositionProgress: Double
)

fun interface ContextualAutopsyProvider {
    /** Permite revelar pistas extras ou ajustar o nível visível conforme ferramenta/perícia do investigador. */
    fun inspect(context: AutopsyInspectionContext): List<net.minecraft.network.chat.Component>
}

data class StagedCorpseSpec(
    val profile: com.mojang.authlib.GameProfile,
    val posture: DownedPosture = DownedPosture.SUPINE,
    val bodyYaw: Double = 0.0,
    val entityScale: Float = 1.0f,
    val initialDecompositionProgress: Double = 0.0,
    val freezeDecomposition: Boolean = true,
    val preventDespawn: Boolean = true,
    val primaryWeaponClass: ForensicWeaponClass = ForensicWeaponClass.UNKNOWN,
    val forensicEvents: List<org.ian.revivemod.common.forensics.ForensicEventRecord> = emptyList(),
    val embeddedProjectiles: List<org.ian.revivemod.common.forensics.EmbeddedProjectile> = emptyList(),
    val lootItems: List<ItemStack> = emptyList(),
    val customEvidence: net.minecraft.nbt.CompoundTag = net.minecraft.nbt.CompoundTag()
)
```

---

### Conclusão Executiva

A arquitetura atual do **ReviveMod** está **muito madura** no isolamento de domínio (`:common` 100% puro, 162 testes unitários, zero dependência dura de Curios/CPM/Iris/EasyKeybind). Antes de congelar a **API v1.0** e iniciar os mods dependentes de **Médico** e **Investigação**, recomenda-se uma única fase curta de estabilização (**Fase 7 — API Freeze & Hardening**) executando os itens **Críticos** e **Altos** da tabela acima: barramento oficial de eventos no `FORGE_BUS`, `@WrapOperation` no Mixin de mensagem de morte, cache de NBT no `PlayerCorpseEntity`, isolamento final de `CpmCompat`/handlers client, `MedicalTreatmentContext`/`TraumaBehavior`, `customEvidence` sob demanda e `ReviveCorpseSceneApi`. Com isso, ambos os mods de RP poderão ser desenvolvidos de forma 100% limpa, modular e livre de Mixins invasivos.
