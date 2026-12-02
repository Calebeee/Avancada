# GAT108 • Nó de Borda: Monitoramento de Vibração e Reconciliação de Dados em Tempo Real

Sistema embarcado distribuído para Android desenvolvido para a disciplina **GAT108**, projetado para aquisição determinística de sensores inerciais, reconciliação estatística de dados, análise espectral online, fusão multi-nó autenticada e sincronização assíncrona com a nuvem.

* **Repositório Oficial:** `https://github.com/Calebeee/Avancada`
* **Hardware de Validação:** Motorola One Fusion (Android 11 / API 30, ARM64)
* **Taxa de Amostragem:** $20\text{ Hz}$ (período determinístico $T_i = 50\text{ ms}$)

---

## 1. Arquitetura em Camadas

O projeto segue uma arquitetura modular com separação estrita de responsabilidades e processamento em memória constante ($O(1)$) no laço crítico:

```text
com.example.avancada/
├── domain/
│   └── VibrationSample.java              # Modelo imutável da amostra triaxial (ax, ay, az, |a|, σ)
├── concurrency/
│   ├── CircularVibrationBuffer.java      # Buffer circular thread-safe em memória constante O(1)
│   ├── VibrationAcquisitionService.java  # Foreground Service (50 ms) com WakeLock e exportação CSV
│   ├── RealTimeProfiler.java             # Instrumentação de WCET e escalonabilidade (Liu & Layland)
│   ├── MultiNodeFusionCoordinator.java   # Comunicação Wi-Fi UDP Broadcast com assinatura HMAC-SHA256
│   └── CloudBackupManager.java           # Fila assíncrona offline-first para backup JSON na nuvem
├── estimation/
│   ├── NoiseCharacterizer.java           # Caracterização de ruído e variância estática/dinâmica
│   ├── BaselineCalibrator.java           # Calibração adaptativa do desvio padrão operacional (σ_op)
│   ├── GrossErrorDetector.java           # Teste estatístico de hipótese 3σ sob restrição de 1g
│   ├── VibrationReconciler.java          # Reconciliação por Mínimos Quadrados Ponderados (WLS)
│   ├── SpectralAnomalyDetector.java      # FFT Radix-2 (64 pontos) + EWMA online com congelamento
│   └── LocalDiagnosticAgent.java         # Fusão tempo-frequência com fallback determinístico (RuleEngine)
├── validation/
│   └── FaultInjector.java                # Injeção determinística de falhas para validação controlada
├── MainActivity.java                     # Dashboard de telemetria em tempo real (5 Hz UI refresh)
└── VibrationWaveformView.java            # Gráfico contínuo de sessão (Nó Local vs. Nó Par UDP)
```

---

## 2. Capacidades Técnicas Implementadas (AV1 + AV2)

### Etapa 1 — Aquisição Determinística, Reconciliação WLS e Calibração (Capacidades 1 a 5)
1. **Aquisição Contínua em Primeiro Plano (`VibrationAcquisitionService`):** Coleta de acelerômetro triaxial em `ForegroundService` a $20\text{ Hz}$ ($T_i = 50\text{ ms}$), mantendo estabilidade temporal mesmo com a tela bloqueada e persistindo registros em CSV.
2. **Buffer Circular $O(1)$ (`CircularVibrationBuffer`):** Armazenamento em anel com acesso concorrente seguro, eliminando realocações dinâmicas e pausas de *Garbage Collector* durante a aquisição.
3. **Reconciliação sob Restrição Física (`VibrationReconciler`):** Aplica Mínimos Quadrados Ponderados (*Weighted Least Squares* — WLS) impondo a restrição física de repouso/regime permanente $\| \mathbf{a} \|_2 = g \approx 9,80665\text{ m/s}^2$, reduzindo o resíduo pós-reconciliação para $\approx 0,000000\text{ m/s}^2$.
4. **Detector de Erro Grosseiro $3\sigma$ (`GrossErrorDetector`):** Rejeita amostras espúrias cujo resíduo bruto exceda $|r| > 3\sigma_{\text{op}}$ antes que contaminem a estimativa de estado.
5. **Calibrador Dinâmico de Baseline (`BaselineCalibrator`) e Gráfico Contínuo (`VibrationWaveformView`):**
   * Recalcula $\sigma_{\text{op}}$ em campo a partir de uma janela de 100 amostras reais da máquina em operação, ajustando automaticamente o limiar $3\sigma$.
   * Exibe o histórico contínuo completo da sessão (até 1.800 pontos / ~90 s), destacando falhas em vermelho de forma persistente.

### Etapa 2 — Tempo Real e Análise Espectral Online (Capacidades 6 e 7)
6. **Análise de Escalonabilidade (`RealTimeProfiler`):**
   * Mede em nanossegundos o tempo de execução ($C_i$) de cada ciclo e rastreia o pior caso observado ($\text{WCET}$).
   * Valida a taxa de utilização da CPU $U = \frac{\text{WCET}}{T_i}$ frente ao limite teórico de **Liu & Layland** ($U \le \ln(2) \approx 69,3\%$).
7. **FFT 64-Pontos e Aprendizagem Online $O(1)$ (`SpectralAnomalyDetector`):**
   * Executa uma **FFT Radix-2 de 64 pontos** (janela de $3,2\text{ s}$, resolução de $0,3125\text{ Hz/bin}$) com remoção de componente DC ($1g$) e janelamento de Hann.
   * Mantém uma Média Móvel Exponencial (EWMA) da energia espectral saudável em memória constante, **congelando o aprendizado (`CONGELADO`)** automaticamente sempre que uma falha ou anomalia é detectada para evitar contaminação do modelo.

### Etapa 3 — Agente Autônomo, Consenso Multi-Nó e Nuvem (Capacidades 8, 9 e 10)
8. **Agente Local de Diagnóstico com Fallback (`LocalDiagnosticAgent`):**
   * Classifica o estado da máquina combinando domínio do tempo ($3\sigma$) e frequência (FFT) em quatro estados: `OPERAÇÃO NOMINAL`, `ALERTA ESPECTRAL (DESBALANCEAMENTO)`, `ERRO GROSSEIRO / IMPACTO REJEITADO` e `FALHA CRÍTICA COMPOSTA`.
   * Inclui um motor de regras determinístico de *fallback* caso entradas numéricas apresentem inconsistência.
9. **Fusão Multi-Nó Autenticada (`MultiNodeFusionCoordinator`):**
   * Transmite e recebe estados via **Wi-Fi UDP Broadcast** (porta `9876`) assinados com **HMAC-SHA256** (`GAT108_EDGE_SECRET_KEY_2026`), descartando pacotes adulterados.
   * Aplica consenso distribuído (`CONSENSO: FALHA` apenas quando dois nós confirmam anomalia simultaneamente) e exibe ambas as curvas sobrepostas no gráfico (**Nó Local** em verde e **Nó Par UDP** em azul ciano).
10. **Paralelismo e Lei de Amdahl:**
    * Avalia o ganho de desempenho distribuído pela **Lei de Amdahl**:
      $$S(N) = \frac{1}{(1 - P) + \frac{P}{N}}$$
      Com fração paralelizável $P = 0,75$ entre $N = 2$ nós de borda, obtém-se $S(2) = 1,60\times$.
11. **Backup Assíncrono na Nuvem (`CloudBackupManager`):**
    * Fila dedicada em *background* (`ExecutorService`) com padrão *offline-first*: grava lotes JSON localmente em `cloud_outbox/` e sincroniza via HTTP POST a cada 200 amostras (10 s) ou sob demanda, sem bloquear o laço de $50\text{ ms}$.

---

## 3. Resultados Validados em Hardware Real

Durante os testes experimentais no **Motorola One Fusion**, o sistema atingiu os seguintes indicadores operacionais:

| Métrica / Indicador | Valor Medido | Critério / Referência |
| :--- | :--- | :--- |
| **Período de Amostragem ($T_i$)** | $50,0\text{ ms}$ ($20\text{ Hz}$) | Determinístico em Foreground Service |
| **Resíduo Pós-Reconciliação WLS** | $0,000000\text{ m/s}^2$ | Restrição física $\| \mathbf{a} \|_2 = 9,80665\text{ m/s}^2$ |
| **Tempo Médio de Ciclo ($C_i$)** | $7,11\text{ ms} \text{ – } 11,55\text{ ms}$ | Baixa latência de processamento |
| **Pior Caso Observado (WCET)** | $24,41\text{ ms} \text{ – } 27,54\text{ ms}$ | Sempre $< T_i$ ($50\text{ ms}$) |
| **Utilização de CPU ($U$)** | $48,8\% \text{ – } 55,1\%$ | **Escalonável** ($U \le 69,3\%$ Liu & Layland) |
| **Resolução Espectral (FFT 64-pt)** | $0,3125\text{ Hz/bin}$ ($0,31 \text{ – } 10\text{ Hz}$) | Detecção de desbalanceamento rítmico |
| **Speedup Teórico Multi-Nó** | $1,60\times$ ($N = 2, P = 0,75$) | Lei de Amdahl |

---

## 4. Como Compilar e Executar

1. Clone o repositório e abra no **Android Studio**:
   ```bash
   git clone https://github.com/Calebeee/Avancada.git
   ```
2. Conecte um dispositivo Android (API 26+) via USB com **Depuração USB** ativada e clique em **Run (`▶`)**.
3. **Teste Multi-Nó Real (Wi-Fi UDP):**
   * Instale o aplicativo em dois dispositivos Android conectados à mesma rede Wi-Fi.
   * Inicie a aquisição em ambos: o indicador alterna automaticamente de `Multi-Nó [Simulado]` para `Multi-Nó [WiFi-UDP]`, exibindo as duas curvas em tempo real no gráfico.