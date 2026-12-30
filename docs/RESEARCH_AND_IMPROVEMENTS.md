# Pesquisa Técnica e Relatório de Melhorias — ReviveMod (NeoForge 1.21.1)

> **Escopo:** Análise arquitetural, visual, sonora, de compatibilidade e performance voltada a elevar o **ReviveMod** ao padrão de produção para servidores de **RP e Dungeon** no Minecraft **NeoForge 1.21.1**, preservando a arquitetura multi-módulo (`:common` puro em Kotlin + adaptador `:neoforge-1.21.1`) para portabilidade facilitada em versões futuras (1.21.4+, 1.22+).

---

## 1. Rig, Malha Contínua, UVs e Compatibilidade com Outros Mods Visuais

### 1.1. Técnicas de Renderização de Membros Dobráveis no Minecraft 1.21.1

Atualmente o mod utiliza uma malha procedural de **3 anéis de vértices** (`ContinuousLimbMesh`) onde o anel central na dobra (cotovelo/joelho/cintura) rotaciona `bendAngle * 0.5f` e o segmento inferior rotaciona `bendAngle`. Essa técnica é excelente por manter 10 quads contínuos sem fendas nem Z-fighting, mas pode evoluir ainda mais:

| Aspecto | Estado Atual (`ContinuousLimbMesh`) | Recomendação Profissional | Prós / Contras |
| :--- | :--- | :--- | :--- |
| **Articulação em dobras extremas (> 110°)** | Anel central plano a `0.5 * bendAngle` pode comprimir levemente a face interna da dobra em ângulos acima de ~115°. | Introduzir **compensação secante limitada** (`1 / cos(min(|halfBend|, 0.65))` apenas na aresta externa da dobra) ou **4º anel de bevel** (2px ao redor da articulação) para joelhos dobrados a 90°–135° (`HALF_KNEELING` / `CRAMPED`). | **Pró:** Silhueta mais orgânica sem "beliscar" a textura da calça.<br>**Contra:** +4 quads por membro (impacto negligenciável se sem alocação de `Vector3f`). |
| **Skin Classic (4×12×4) vs Slim (3×12×4)** | Base e overlays `+0.25f` já são exatos em 64×64; mangas de armadura usam largura 4px centralizada. | Manter largura UV de 4px para armaduras vanilla, mas aplicar `scaleX = 0.88f` opcional na manga da armadura em skins Slim para evitar aspecto "quadrado" excessivo nos ombros finos. | **Pró:** Melhor proporção estética em skins Alex.<br>**Contra:** Pequena diferença em relação ao `HumanoidArmorLayer` vanilla. |
| **Armaduras Customizadas de Outros Mods** | `ArticulatedPlayerRigRenderer` renderiza `ArmorItem` via `ArmorMaterial.layers()`, `ArmorTrim` e `armorEntityGlint`. Armaduras 3D de GeckoLib, Create, Ars Nouveau ou Mekanism não aparecem enquanto o rig customizado cancela `PlayerRenderer.render`. | Consultar `IClientItemExtensions.of(stack).getHumanoidArmorModel(...)` como **fallback seletivo**: para armaduras vanilla/padrão usar nossa malha dobrável contínua; para armaduras 3D customizadas (quando `getHumanoidArmorModel` retorna um modelo customizado diferente do `HumanoidModel` padrão), sincronizar as rotações do segmento superior (`head`, `body`, `rightArm`, `leftArm`, `rightLeg`, `leftLeg`) e delegar o draw daquele slot ao modelo da armadura. | **Pró:** Suporte automático a armaduras 3D de modpacks de RP/Dungeon.<br>**Contra:** Partes 3D customizadas rígidas não dobrarão no cotovelo/joelho (apenas no ombro/quadril), mas jamais ficarão invisíveis. |
| **Armor Trims e Tintura** | Já suportado via `TextureAtlasSprite.wrap(...)` sobre `Sheets.ARMOR_TRIMS_SHEET` e `DyedItemColor`. | Garantir que trims com `decal = true` usem `RenderType.armorCutoutNoCull` / `Sheets.armorTrimsSheet(true)` e evitar emitir o passe de `glint` duas vezes quando `trim != null`. | **Pró:** Menos draw calls e fidelidade visual 100% com vanilla. |
| **Capas e Elytra** | Atualmente não renderizadas no rig customizado (cancelamento no `PlayerRendererMixin`). | **Capa:** Renderizar `CapeLayer` simplificada presa ao `upperTorso`, repousando achatada atrás das costas em `PRONE`/`HALF_KNEELING` e oculta/colada ao chão em `SUPINE` (para não atravessar o piso).<br>**Elytra:** Renderizar asas fechadas dobradas junto às costas (sem abrir, pois planar é bloqueado enquanto caído). | **Pró:** Jogadores com capa ou elytra não perdem identidade visual ao cair.<br>**Contra:** Exige clamp de ângulo no chão (`minPitch`) para evitar clipping com o bloco abaixo. |
| **Itens na Mão e Escudo** | Já acoplados ao antebraço dobrado com `ItemInHandRenderer`. | Adicionar um pequeno ajuste de pivô quando `player.isUsingItem && SHIELD_BLOCK` em `LIGHT + SUPINE`, inclinando o escudo para frente/cima (protegendo tronco/cabeça em vez de ficar perpendicular ao chão). | **Pró:** Defesa com escudo de costas fica legível em 3ª pessoa e em RP.<br>**Contra:** Requer ajuste fino por teste visual em F5. |

---

### 1.2. Matriz de Compatibilidade com Mods Populares (NeoForge 1.21.1)

O ponto mais sensível do nosso pipeline atual é o `@Inject(method = "render", at = @At("HEAD"), cancellable = true)` em `PlayerRendererMixin`. Ele garante zero interferência quando o jogador está `ALIVE`, mas exige cuidados específicos quando o jogador está caído/reanimando em modpacks grandes:

| Mod | Causa Potencial de Conflito | Estratégia Recomendada (Sem Dependência Dura) |
| :--- | :--- | :--- |
| **Sodium + Iris Shaders** | 1) Iris usa um pipeline próprio de shadow/g-buffer (`ExtendedShader` / `ShadowRenderer`). Desenhar com `RenderType.entityTranslucent` + `VertexConsumer` padrão do `MultiBufferSource` **é compatível** com Iris/Sodium, mas `PostChain` vanilla (`GameRenderer#loadEffect`) **conflita ou é ignorado** quando um shader pack está ativo.<br>2) `RenderType.armorEntityGlint()` em alguns shader packs exige normals unitários válidos (já garantidos por `ContinuousLimbMesh`). | • Manter 100% da renderização do rig passando por `MultiBufferSource` + `RenderType` padrão (nunca usar chamadas diretas de `RenderSystem`/`GL11` durante a passagem de entidades).<br>• Para shaders do `SEVERE`, detectar via reflexão `IrisApi.getInstance().isShaderPackInUse()` e alternar automaticamente para overlays via `RegisterGuiLayersEvent`. |
| **First-Person Model (tr7zw)** | O First-Person Model renderiza o corpo do jogador em primeira pessoa com a câmera presa à cabeça. Se o nosso `PlayerRendererMixin` interceptar e cancelar o render durante o passe de primeira pessoa, a câmera pode atravessar o tronco ou mostrar a cabeça dentro da visão. | • Detectar quando `Minecraft.getInstance().options.cameraType.isFirstPerson && player == mc.cameraEntity` **e** `ModList.get().isLoaded("firstperson")`.<br>• Permitir uma opção de config client-side para ocultar a cabeça (`headRig.head.visible = false`) no passe em 1ª pessoa ou delegar a câmera ao deslocamento de olho (`0.38f` em deitado, `0.95f` em `HALF_KNEELING`). |
| **ParCool** | ParCool modifica `Pose`, `EntityEvent.Size`, `PlayerModel` e câmera (rolamento, crawl, escalada). Se o jogador cair durante uma manobra do ParCool, ambos os mods disputam `forcedPose` e `PlayerModel.setupAnim`. | • Garantir prioridade de mixin mais alta (`priority = 1100`) apenas quando `state.isDowned || inReviveSession`.<br>• Bloquear teclas/ações de parkour quando caído (ou cancelar estado de ação via bridge opcional se `ModList.get().isLoaded("parcool")`). |
| **Curios API** | Ao cancelar `PlayerRenderer.render` no `HEAD`, a `CuriosLayer` (mochilas, anéis visíveis, capas, amuletos, futuros sinalizadores/curativos) não é executada enquanto o jogador está caído. | • Criar um módulo de integração opcional (`compat/CuriosRigCompat`) carregado apenas se `ModList.get().isLoaded("curios")`: invocar renderizadores de Curios montados no espaço transformado de `head`/`upperTorso`/`hips` do nosso rig (essencial se a Fase 6 adicionar itens de Curios como Sinalizador ou Kit Médico). |
| **GeckoLib** | Armaduras GeckoLib usam `GeoArmorRenderer` (via `IClientItemExtensions`) que espera `HumanoidModel` como referência de bones. | • No `renderArmorLayers`, detectar `GeoArmorRenderer` (ou qualquer `IClientItemExtensions` customizado) e preencher um `HumanoidModel` proxy com os ângulos do segmento superior da nossa `ArticulatedPose` para renderizar a armadura 3D sincronizada ao corpo caído. |
| **PlayerAnimator / Better Combat** | PlayerAnimator injeta animações em `PlayerModel.setupAnim` e `PlayerRenderer.setupRotations` com alta prioridade. | • Como nosso `PlayerRendererMixin` cancela no `HEAD` somente quando o jogador está caído/em revive (e delega 100% ao vanilla quando `ALIVE`), **não há conflito fora do estado caído**. Para evitar que animações de ataque do Better Combat ou emotes do PlayerAnimator sobrescrevam o `LIGHT + SUPINE`, definir `@Mixin(value = PlayerRenderer.class, priority = 1200)` e não aplicar `PlayerModelMixin` quando `tryRender` já assumiu o controle (removendo código duplicado legado de `ReviveClientPoseRenderer` quando inativo). |
| **Epic Fight** | Epic Fight substitui completamente o renderizador do jogador (`PatchedPlayerRenderer`) por meio de `RenderPlayerEvent.Pre` (evento NeoForge), antes mesmo de `PlayerRenderer.render` rodar em alguns modos (`Battle Mode`). | • Escutar `RenderPlayerEvent.Pre` com `EventPriority.HIGHEST` quando `state.isDowned || inReviveSession`: se `ModList.get().isLoaded("epicfight")`, renderizar nosso `ArticulatedPlayerRigRenderer` diretamente e cancelar `RenderPlayerEvent.Pre` (impedindo Epic Fight de desenhar o modelo em pé por cima ou substituir o nosso rig). |

---

## 2. Estilo Visual, Atmosfera e Feedback (UI / HUD / Shaders)

### 2.1. Efeitos Imersivos para o Estágio `SEVERE` (Seguros com Iris/Sodium e Sem Enjoo)

O estágio `SEVERE` deve transmitir gravidade e perda gradual de consciência **sem** provocar náusea (evitar distorções de onda estilo *Nausea* do Minecraft) e **sem** quebrar sob Iris/Sodium:

#### Arquitetura em 2 Camadas (Fall-through Seguro)
1. **Camada Universal (100% compatível com Iris, Sodium, Embeddium e Vanilla):**
   - Registrada via `RegisterGuiLayersEvent` (acima de `VanillaGuiLayers.CAMERA_OVERLAYS`, desenhada no `RenderGuiLayerEvent.Post` usando `GuiGraphics` padrão):
   - **Vinheta Radial Pulsante:** Textura radial suave (preto nas bordas + leve tom carmesim translúcido apenas nos 15% externos) cuja opacidade pulsa sincronizada ao batimento cardíaco (`baseAlpha = 0.35 + 0.35 * (1 - remainingRatio)`, pulso `+0.08 * heartbeatCurve`).
   - **Escurecimento de "Pálpebras Pesadas" (opcional nos últimos 20% do tempo):** Suave fechamento gradual de vinheta vertical superior/inferior em ciclos lentos (nunca escurecendo 100% a tela para não impedir a leitura de chat/amigos se aproximando).
   - **Partículas Sutis no Mundo (3ª pessoa e aliados):**
     - `MEDIUM`: gotículas discretas de sangramento (`DustParticleOptions` vermelho-escuro, 1 partícula a cada 8–12 ticks perto do tronco — nunca spam visual).
     - `SEVERE`: gotículas levemente mais frequentes + partículas sutis de respiração (`ParticleTypes.CLOUD` em escala reduzida / baixa velocidade saindo da região da cabeça a cada ~35 ticks).
2. **Camada Pós-Processamento Opcional (`PostChain` de Desaturação + Blur Suave):**
   - Utilizar um `PostChain` JSON leve (apenas 2 passes: dessaturação parcial 40%–75% proporcional ao tempo restante + blur separável de raio curto `1.5–2.5px` nas bordas).
   - **Proteção obrigatória contra Iris:** Só ativar o `PostChain` se:
     - `!IrisCompat.isShaderPackInUse()` (verificação segura via reflexão sem dependência de compilação);
     - E a opção client-side `enableSeverePostShader` estiver habilitada (padrão `true`, mas desativável por jogadores sensíveis ou com GPU integrada).
   - Se Iris estiver ativo, a Camada 1 compensa automaticamente aplicando um overlay de dessaturação leve via blend multiplicativo/cinza translúcido no `GuiGraphics`, mantendo a atmosfera coerente a 0% de risco de tela preta.

> **Acessibilidade & Anti-Enjoo (Motion Sickness):** Sempre incluir na config client-side `reducedMotionEffects` (desativa micro-oscilação de câmera/pulso agressivo, mantendo apenas vinheta estática limpa) e `bloodParticlesEnabled` (permite trocar partículas vermelhas por partículas neutras de exaustão/poeira para streamers).

---

### 2.2. HUD Minimalista e Diegético (Substituindo o Excesso de Texto na Action Bar)

A Action Bar atual foi ótima para debug nas Fases 2–3.9, mas em produção para servidores de RP/Dungeon textos longos (`Caído: LEVE (24s ✦-25%) | De Costas | [R] Virar`) poluem a tela e competem com plugins/mods de RPG que também usam a Action Bar.

#### Proposta de HUD Limpo (via `RegisterGuiLayersEvent`):
1. **Para o Jogador Caído (Centro-Inferior, acima da hotbar):**
   - **Anel / Arco de Estágio Compacto (32×32 px):** Mostra o tempo restante do estágio atual como um arco circular drenando suavemente (Amarelo = `LIGHT`, Laranja = `MEDIUM`, Vermelho escuro = `SEVERE`), com o contador numérico discreto no centro (`24s`).
   - **Micro-ícones de Modificadores Ativos (ao lado do arco):** Em vez de texto, pequenos ícones 9×9 px com brilho sutil quando ativos:
     - Ícone de pausa (`||`) quando um aliado está levantando;
     - Ícone de escudo/âncora quando parado (`-25%`);
     - Ícone de coração/maçã quando vida/fome cheias (`-5%`);
     - Ícone de estrela/amuleto quando `downed_timer_resistance > 0`.
   - **Prompts de Tecla Ultra-Curto (2 pílulas minimalistas):** Ex.: `[R] Virar` ou em `HALF_KNEELING` `[V] Levantar` · `[Shift] Deitar`, com opacidade suave (75%) que some automaticamente durante transições.
2. **Para Ajudantes durante Revive:**
   - **Anel Radial de Progresso ao redor da Mira (Crosshair Ring):** Um arco fino ao redor do retículo central preenchendo de `0%` a `100%`, com uma **marcação clara no ponto de 50%** (para o checkpoint `HALF_KNEELING` no estágio `LIGHT`!) e pequenos pontos/ícones indicando quantos ajudantes estão ativos + indicador discreto caso esteja em área apertada (`-5%`) ou com item na mão principal (`-5%`).
   - Durante `APPROACHING`, exibir apenas um indicador sutil `"Aproximando..."` em cinza-claro abaixo da mira, sem barra de progresso enganosa.
3. **Indicador Diegético para Aliados Próximos (In-World):**
   - Ícone discreto (cruz médica / pulso de estágio + tempo restante em segundos) flutuando suavemente `0.6` blocos acima do jogador caído ou da `OfflineDownedEntity` dentro de um raio configurável (ex.: 24 blocos, opcionalmente visível apenas para membros do mesmo Scoreboard Team / FTB Teams), com fade-out progressivo por distância.

---

## 3. Design Sonoro (Áudio Imersivo)

### 3.1. Estratégias para Áudio Abafado no Estágio `SEVERE`

Existem duas abordagens técnicas no Minecraft 1.21.1, e a melhor arquitetura de produção combina ambas em **cascata segura**:

#### Camada Primária: Filtro Passa-Baixa Real via OpenAL EFX (`EXTEfx`)
- O Minecraft 1.21.1 usa **LWJGL OpenAL Soft**, que inclui a extensão `org.lwjgl.openal.EXTEfx`.
- **Como funciona:**
  1. Verificar na inicialização do `SoundEngine` se `ALC10.alcIsExtensionPresent(device, EXTEfx.ALC_EXT_EFX_NAME)` retorna `true` e se o contexto OpenAL tem suporte a filtros.
  2. Criar **um único** filtro global `lowPassFilterId = EXTEfx.alGenFilters()` configurado com `AL_FILTER_TYPE = AL_FILTER_LOWPASS`, `AL_LOWPASS_GAIN = 0.85f`, `AL_LOWPASS_GAINHF = 0.14f` (corta frequências agudas, gerando abafamento realista de perda de consciência!).
  3. Ao iniciar sons no cliente (via Mixin leve em `Channel` / `SoundEngine`) enquanto o jogador local estiver em `SEVERE`, anexar `AL10.alSourcei(sourceId, EXTEfx.AL_DIRECT_FILTER, lowPassFilterId)` **exceto** para os sons internos do próprio mod (`revivemod:*`, batimento cardíaco e voz/chat de mods como Simple Voice Chat).
  4. Ao sair de `SEVERE` (ou ao fechar o jogo), remover o filtro (`alSourcei(sourceId, AL_DIRECT_FILTER, EXTEfx.AL_FILTER_NULL)`) e liberar com `alDeleteFilters` no shutdown.
- **Compatibilidade com *Sound Physics Remastered*:** Se `ModList.get().isLoaded("sound_physics_remastered")` estiver presente, **desativar** o override direto de `AL_DIRECT_FILTER` (para não disputar slots EFX) e cair automaticamente para a Camada Fallback abaixo.

#### Camada Fallback (100% Portável, Zero Risco de Crash de Driver OpenAL)
- Interceptar `PlaySoundEvent` (NeoForge client event) quando o jogador local estiver em `SEVERE`:
  - Envolver o `SoundInstance` com um `DelegatingSoundInstance` que atenua seletivamente o volume e reduz levemente o pitch (`0.82f–0.90f`) por `SoundSource`:
    - `HOSTILE`, `AMBIENT`, `WEATHER`, `BLOCKS`, `NEUTRAL`: volume `× 0.35`, pitch `× 0.85`;
    - `PLAYERS`: volume `× 0.50`, pitch `× 0.90`;
    - `MUSIC`: volume `× 0.20`;
    - `MASTER` / `VOICE` / sons `revivemod:*`: preservados em `1.0` para manter comunicação de RP inteligível.
- **Camada de Batimento Cardíaco + Zumbido Suave (`TickableSoundInstance`):**
  - `HeartbeatSoundInstance` contínuo enquanto em `SEVERE` (e opcionalmente sutil nos últimos 20% do `MEDIUM`): o intervalo entre batidas acelera suavemente de `1.1s` (~55 BPM) para `0.55s` (~110 BPM) conforme `remainingStageTicks / maxStageTicks` se aproxima de `0`.
  - Zumbido (`tinnitus`) extremamente baixo (volume máx. `0.08`, totalmente configurável e desativável na config client-side por conforto auditivo).

---

### 3.2. Catálogo de Efeitos Sonoros Recomendados (`sounds.json`)

Todos os eventos devem ser registrados sob `revivemod:*` (com fallback limpo para sons vanilla até os assets `.ogg` dedicados serem adicionados):

| Evento de Gameplay | Evento de Som Sugerido | Característica Sonora & Alcance |
| :--- | :--- | :--- |
| **Queda no chão (`ALIVE → LIGHT`)** | `revivemod:player.fall_impact` | Baque abafado de corpo + som sutil do `SoundType` do bloco abaixo (grama, pedra, madeira, metal). Raio ~14 blocos. |
| **Virar no chão (`SUPINE ↔ PRONE`)** | `revivemod:player.turn_over` | Farfalhar curto de tecido/armadura + leve atrito no solo (~0.4s). Raio ~8 blocos. |
| **Arrastar / Engatinhar** | `revivemod:player.crawl_step` | Passo arrastado baixo sincronizado ao `walkDistance` (muito mais suave que passos em pé). Raio ~6 blocos. |
| **Escalada lenta de 1 bloco** | `revivemod:player.ledge_climb` | Som de mãos agarrando borda + esforço curto ao concluir no topo. Raio ~8 blocos. |
| **Agravamento (`LIGHT → MEDIUM`)** | `revivemod:stage.worsen_medium` | Expiração pesada + pulso grave curto (local mais audível para o caído, discreto para aliados próximos). |
| **Agravamento (`MEDIUM → SEVERE`)** | `revivemod:stage.worsen_severe` | Queda de tom sub-grave (efeito de "apagão") iniciando imediatamente o abafamento e batimento cardíaco. |
| **Checkpoint 50% (`HALF_KNEELING`)** | `revivemod:revive.checkpoint_half` | Tom orgânico suave (respiração aliviada + apoio de joelho/mão) sinalizando que o checkpoint foi travado. |
| **Início / Puxão de Revive** | `revivemod:revive.pull_effort` | Som breve de agarre de tecido/mão ao entrar em `LIFTING` (diferente para `HAND_PULL` vs `HEAVY_TWO_HAND_LIFT`). |
| **Revive Concluído (`→ ALIVE`)** | `revivemod:revive.complete` | Inspiração firme + som sutil de recuperação (sem "fanfarra" arcade que quebre imersão de RP). |
| **Bônus de Timer Ativo** | `revivemod:timer.stabilized_cue` | Substituir o `NOTE_BLOCK_BASEDRUM` temporário por uma respiração calma/pulso orgânico quase imperceptível. |

---

## 4. Arquitetura, Performance e Portabilidade Futura

### 4.1. Auditoria de Gargalos Encontrados na Base Atual

Uma revisão direta dos arquivos atuais do repositório revelou **6 gargalos concretos** que não aparecem no singleplayer, mas impactariam servidores com **50–150+ jogadores**:

| # | Localização Atual | Gargalo Identificado | Correção Recomendada |
| :---: | :--- | :--- | :--- |
| **1** | `OfflineDownedService.findLoadedEntity` | Quando a `OfflineDownedEntity` está em chunk descarregado, o cache `spawnedEntities` falha na lookup e o método faz fallback iterando `for (level in server.allLevels) for (entity in level.allEntities)` — **O(N_entidades)** em todo o servidor! | Remover o scan global em `allEntities`! Manter o índice `spawnedEntities` estritamente via eventos `EntityJoinLevelEvent` / `EntityLeaveLevelEvent` (O(1) garantido mesmo com 10.000+ entidades no servidor). |
| **2** | `OfflineDownedService.onServerTick` | Chama `savedData.setDirty()` **a cada tick** enquanto existir ao menos 1 registro `ACTIVE` (porque `remainingTicks` decrementa todo tick). Isso força serialização completa da `SavedData` em todo ciclo de auto-save. | Decrementar `remainingTicks` em memória e só chamar `savedData.setDirty()` em transições de estágio, dano, revive, login/logout ou em um intervalo fixo (ex.: a cada 100 ticks = 5s) e em `ServerStoppingEvent`. |
| **3** | `MobAggroHandler.clearNearbyMobAggroAroundEntityIfIgnored` | Chamado a cada 20 ticks por jogador caído em `ReviveEventHandler.onPlayerTickPost` com `boundingBox.inflate(48.0)` (volume de **96×96×96 blocos**!). Com 10 jogadores caídos numa dungeon cheia de mobs, são 10 queries espaciais enormes por segundo. | Como `LivingChangeTargetEvent` já impede **novos** triggers instantaneamente (O(1)), executar o scan de 48 blocos **apenas na transição** de estágio (`ENTERED_DOWNED`, `ESCALATED_STAGE`), e reduzir o safety-net periódico para raio de 20 blocos a cada 60 ticks (3s) — ou apenas para mobs com `Brain` próximo. |
| **4** | `DownedPhysicsHelper.isExternalPhysicsActive` | Executa um loop `3×3` de `level.getBlockState(...)` (10 lookups de bloco) **todo tick** no cliente e servidor para todo jogador caído. | Checar primeiro `deltaMovement` (se `abs(dy) > 0.08` ou velocidade horizontal > limite normal) antes de consultar blocos vizinhos, reduzindo os lookups de 10/tick para 1/tick (`belowPos`) em repouso. |
| **5** | `ContinuousLimbMesh` (Client Render) | Aloca `Vector3f` (12 objetos por `renderLimb`/`renderTorso` × até 10 chamadas por jogador contando pele + overlays + armadura + trims + glint = **~120 alocações por frame por jogador caído**). | Substituir `Ring(Vector3f, ...)` por buffers reutilizáveis primitivos (`FloatArray(12)` em `ThreadLocal` ou campos pré-alocados no render thread) -> **0 bytes alocados por frame**, eliminando micro-stutters de GC em 144+ FPS. |
| **6** | `ArticulatedPlayerRigRenderer.smoothedPoses` | `ConcurrentHashMap<Int, SmoothedRigFrame>` só limpa entradas no `LoggingOut` ou quando `tryRender` retorna `false` — entidades `OfflineDownedEntity` ou jogadores remotos que saem do alcance de tracking permanecem no mapa até o jogador deslogar. | Limpar `smoothedPoses.remove(entity.id)` em `EntityLeaveLevelEvent` no cliente (e fazer sweep de entradas com `nowNanos - lastRenderNanos > 5s`). |

> **Observação extra de Rede:** Atualmente `ServerReviveService` envia `SyncReviveSessionPayload` a cada 2 ticks durante o revive. Em servidores cheios, sincronizar a cada **4–5 ticks** (enviando imediato em entrada/saída de ajudante, mudança `APPROACHING → LIFTING`, 50% e 100%) e interpolar `progress` localmente no cliente com base na taxa recebida reduz o tráfego de rede de sessões em ~60% mantendo animação 100% lisa.

---

### 4.2. Recomendações Arquiteturais para as Próximas Fases

#### Fase 4 — Lesão por Região do Corpo + Cura por Causa do Dano (`TraumaState`) + Cama
- **Domínio puro no `:common` (`trauma/`):**
  - Expandir `TraumaState` com `BodyRegion` (`HEAD`, `TORSO`, `ARMS`, `LEGS`) inferida a partir de `DamageCategory` + altura relativa do impacto (`hitY - player.y`, mantendo fallback limpo por categoria):
    - `FALL` → `LEGS` (lentidão leve, sem sprint até descansar/tala);
    - `EXPLOSION` / `MAGIC` → `HEAD` (visão ligeiramente fatigada, regeneração natural reduzida);
    - `PHYSICAL` → `TORSO` ou `ARMS` (menor velocidade de mineração/ataque);
    - `POISON` → `TORSO` (efeito sistêmico tratável com leite/antídoto + repouso);
    - `FIRE` → `TORSO` / pele (queimadura tratável com água/compressa + repouso).
  - Criar `TraumaRecoveryCalculator` no `:common` definindo multiplicadores de recuperação:
    - **Repouso em cama** (mesmo durante o dia, sem precisar pular a noite — "deitar para descansar" via interação ou flag de descanso): `× 4.0` velocidade de recuperação;
    - **Tratamento específico por causa** (ex.: Balde de Leite para `POISON`, Poção de Regeneração/Cura ou Bandagem para `PHYSICAL`/`FALL`, Poção de Resistência ao Fogo/água para `FIRE`): aplica redução imediata de severidade (`-40%` a `-100%` do `restTargetTicks`), recompensando preparo tático em dungeons sem travar o gameplay por minutos inteiros.
  - Expor penalidades via **Attribute Modifiers transitórios** (`AttributeModifier` com `ResourceLocation` fixo do mod), evitando conflitos com poções vanilla e limpando automaticamente ao recuperar ou morrer.

#### Fase 5 — Sistema de Carregar Jogador Caído (No Colo / Ombro / Costas)
- **Reuso direto do motor `animation/rig`:**
  - Criar `CarrySession` e `CarryManager` no `:common` (espelhando `ReviveManager`): indexado por `carrierId` ↔ `carriedId`, com suporte a carregar tanto jogadores vivos caídos quanto `OfflineDownedEntity` (incrível para RP/Dungeon: tirar o amigo desconectado da sala do boss!).
  - **Física sem bugs de colisão/sufocamento:**
    - Em vez de usar `startRiding` (que força postura sentada vanilla e trava câmera/interações), manter o carregado posicionado suavemente no ponto de ancoragem do ombro/costas do carregador (`carried.setPos(...)` + `noPhysics` **NÃO** recomendado por anti-cheat; preferir hitbox compacta `0.4×0.4×0.4` centrada no peito do carregador + `shouldIgnoreEntityPush` já existente!).
    - Penalidade configurável de velocidade de movimento e bloqueio de sprint/escudo enquanto carrega; soltar instantaneamente (com queda curta segura) ao apertar Shift+R, receber dano pesado (configurável) ou cair.
  - **Timer enquanto carregado:** Configurável (ex.: timer corre 30%–50% mais devagar enquanto carregado, incentivando resgatar o aliado para local seguro antes de iniciar o revive!).

---

### 4.3. Estratégia de Portabilidade Futura (Minecraft 1.21.4+ / 1.22+)

A partir do **Minecraft 1.21.2/1.21.4**, a Mojang introduziu uma mudança estrutural importante no cliente: **`EntityRenderState` (`PlayerRenderState`)** — os `EntityRenderer` não recebem mais diretamente a entidade viva durante `render(...)`, mas sim um objeto `RenderState` preenchido em `extractRenderState(entity, state, partialTick)`.

Como nossa arquitetura já está preparada — e como blindá-la ainda mais:
1. **Manter 100% das regras, matemática, poses e sessões em `:common`:** Já estamos em excelente forma (`0` imports de MC/NeoForge).
2. **Isolar a extração de dados de renderização em um DTO próprio (`RigRenderSnapshot`):**
   - No adaptador `:neoforge-1.21.1`, separar `ArticulatedPlayerRigRenderer` em duas etapas puras:
     - `extractSnapshot(entity, partialTick): RigRenderSnapshot` (lê `PlayerSkin`, `EquipmentSlot`s, `ArticulatedPose`, `overlay`, `yaw`);
     - `renderSnapshot(snapshot, poseStack, bufferSource, packedLight)` (usa **apenas** `RigRenderSnapshot`, sem tocar em `LivingEntity`!).
   - Ao portar para **1.21.4+**, bastará mover `extractSnapshot` para o `extractRenderState` do novo pipeline da Mojang — **90% do renderizador permanecerá idêntico**!
3. **Encapsular Data Attachments, `ModConfigSpec` e `CustomPacketPayload` em interfaces finas:** Permite suportar facilmente NeoForge 1.21.4+, Fabric/Quilt ou futuras versões apenas reimplementando o módulo adaptador mantendo `:common` 100% compartilhado.

---

## 5. Roadmap Priorizado (Impacto vs Esforço)

| # | Melhoria Proposta | Categoria | Impacto Visual / Gameplay | Esforço | Prioridade | Fase Sugerida |
| :---: | :--- | :--- | :---: | :---: | :---: | :---: |
| **1** | Eliminar scan global `allEntities` em `OfflineDownedService` + `setDirty()` em lote + reduzir scan periódico do `MobAggroHandler` | Performance / Servidor | **Alto** (estabilidade em servidores 50+ players) | **Baixo** | **P0 — Crítica** | Pré-Fase 4 |
| **2** | Zero-allocation buffers em `ContinuousLimbMesh` + limpeza de `smoothedPoses` em `EntityLeaveLevelEvent` | Performance / Client | **Médio-Alto** (FPS estável sem GC stutter) | **Baixo** | **P0 — Crítica** | Pré-Fase 4 |
| **3** | Efeitos do `SEVERE` em 2 camadas (Vinheta pulsante via `RegisterGuiLayersEvent` + `PostChain` seguro com detecção de Iris + partículas sutis) | Atmosfera / Visual | **Muito Alto** | **Médio** | **P1 — Alta** | Fase 4 |
| **4** | Design sonoro imersivo (`EXTEfx` low-pass com fallback por `PlaySoundEvent` + batimento cardíaco dinâmico + SFX de queda/virar/50%/revive) | Áudio / Imersão | **Muito Alto** | **Médio** | **P1 — Alta** | Fase 4 |
| **5** | Sistema completo de Trauma Pós-`SEVERE` (lesão por `BodyRegion` + cura por causa do dano + descanso em cama via Attribute Modifiers) | Gameplay Core | **Muito Alto** | **Médio-Alto** | **P1 — Alta** | Fase 4 |
| **6** | HUD minimalista e diegético (arco de estágio + anel radial de revive com marcação de 50% + ícone in-world para aliados) | UI / UX | **Muito Alto** | **Médio** | **P1 — Alta** | Fase 4 / 4.5 |
| **7** | Fallback de `IClientItemExtensions` para armaduras 3D de outros mods (GeckoLib/Create/Ars) + compatibilidade `Epic Fight` / `Curios` | Compatibilidade Modpacks | **Alto** | **Médio** | **P2 — Média** | Fase 4.5 / 5 |
| **8** | Sistema de Carregar Aliado Caído (incluindo `OfflineDownedEntity`) com `CarrySession` e poses sincronizadas no `animation/rig` | Gameplay / RP | **Muito Alto** | **Alto** | **P2 — Média** | Fase 5 |
| **9** | Renderização de Capa/Elytra no rig articulado + ajuste de ângulo de escudo em `LIGHT + SUPINE` | Polimento Visual | **Médio** | **Baixo-Médio** | **P2 — Média** | Fase 5 |
| **10** | Refatorar `ArticulatedPlayerRigRenderer` com `RigRenderSnapshot` (preparação direta para `EntityRenderState` do MC 1.21.4+) | Portabilidade | **Médio** (longo prazo) | **Baixo** | **P3 — Planejada** | Pré-Port 1.21.4 |
| **11** | Menu GUI de configuração in-game (client/server) + itens dedicados de RP (Bandagem, Tala, Sinalizador em slot Curios) | Conteúdo / UX | **Alto** | **Alto** | **P3 — Planejada** | Fase 6 |
