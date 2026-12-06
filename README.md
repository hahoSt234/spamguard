<p align="center">
  <img src="web-app/logo-full.png" alt="SpamGuard logo" width="420">
</p>

<h3 align="center">Smart email spam classifier: a Weka SVM model served through a web interface</h3>

<p align="center">
  <img alt="Accuracy" src="https://img.shields.io/badge/accuracy-94.31%25-0a8f8f">
  <img alt="ROC" src="https://img.shields.io/badge/ROC%20area-0.939-0a2540">
  <img alt="Weka" src="https://img.shields.io/badge/Weka-3.9.6-0a2540">
  <img alt="Java" src="https://img.shields.io/badge/Java-11%2B-e5484d">
</p>

<p align="center">
  <b><a href="LIVE_DEMO_URL">▶ Try the live demo</a></b>
</p>

---

## Overview

SpamGuard takes the raw text of an email and tells you whether it is **spam** or **not spam**.

I trained and compared several classifiers in **Weka** on the UCI **Spambase** dataset (4,601 emails, 57 features). Then I took the best model out of Weka and connected it to a real application: a small Java server that loads the saved model, plus a web interface where you paste an email and get the prediction.

![SpamGuard screenshot](docs/screenshot.png)

## Experiments

12 experiments plus a ZeroR baseline, all evaluated with 10-fold cross-validation:

| Model | Settings tried |
|---|---|
| SVM (SMO) | C = 0.5, 2, 8 × kernels: PolyKernel, NormalizedPolyKernel, RBFKernel |
| Naive Bayes | with and without supervised discretization |
| SMO + supervised Discretize | best configuration from above |
| ZeroR | baseline (always predicts the majority class) |

**Best model:** `FilteredClassifier` = supervised `Discretize` → `SMO` (C = 8, NormalizedPolyKernel)

| Metric | Value |
|---|---|
| Accuracy | **94.31%** (ZeroR baseline: 60.6%) |
| Weighted F-measure | 0.943 |
| ROC area | 0.939 |
| MCC | 0.881 |

Confusion matrix (4,601 emails):

| | Predicted: not spam | Predicted: spam |
|---|---|---|
| **Actual: not spam** | 2,669 | 119 |
| **Actual: spam** | 143 | 1,670 |

### Avoiding data leakage

My first run applied `Discretize` in Weka's Preprocess tab, before cross-validation. That run scored 94.46%, but the discretization bins had been learned from all 4,601 emails, including the ones later used for testing.

Wrapping the filter and the classifier in a single `FilteredClassifier` fixes this: in every fold, the bins are learned from the training part only. That honest score is **94.31%**. It also means the saved model carries its own preprocessing, so new emails go through exactly the same pipeline.

### Most informative features (InfoGain)

| Rank | Feature | InfoGain |
|---|---|---|
| 1 | `char_freq_!` | 0.284 |
| 2 | `char_freq_$` | 0.261 |
| 3 | `capital_run_length_longest` | 0.238 |
| 4 | `word_freq_remove` | 0.213 |
| 5 | `word_freq_your` | 0.210 |

Symbols and runs of capital letters separate spam from normal email more strongly than most individual words.

## How the model is connected to the app

```
Email text ──► Feature extraction (57 Spambase features)
           ──► spam_smo.model  [ Discretize → SMO ]
           ──► Spam / Not spam (+ confidence) ──► Web UI
```

1. **Export.** The trained `FilteredClassifier` is saved from Weka Explorer (*Save model*). The file holds the trained model and the training header (attribute names and order).
2. **Load.** `SpamServer.java` loads it with `weka.core.SerializationHelper.readAll()`.
3. **Feature extraction.** The email text is converted into the same 57 features defined by Spambase: 48 word frequencies, 6 character frequencies and 3 capital-letter run statistics.
4. **Predict.** An `Instance` is built on the saved header, then `classifyInstance()` and `distributionForInstance()` give the class and the confidence.
5. **Serve.** A lightweight Java HTTP server (`com.sun.net.httpserver`, no extra dependencies) exposes `POST /predict`. `index.html` calls it and shows the result, highlighted words and the top features.

## Run it locally

**Requirements:** JDK 11 or newer. `weka.jar` (Weka 3.9.6, the version the model was saved with) is included in the repository.

1. Clone or download this repository.
2. **Web app:** double-click `web-app/run_web.bat`. Your browser opens at `http://localhost:8080`.
   **Desktop app:** double-click `desktop-app/run.bat`.

On macOS or Linux:

```bash
cd web-app
javac -cp ../weka.jar SpamServer.java
java -cp ../weka.jar:. SpamServer
```

## Project structure

```
├── spam_smo.model        trained Weka model (Discretize + SMO)
├── weka.jar             Weka 3.9.6 library (GPL-3.0)
├── Dockerfile           container used for the live deployment
├── web-app/
│   ├── SpamServer.java   Java server: loads the model, extracts features, predicts
│   ├── index.html        web interface
│   ├── logo-*.png
│   └── run_web.bat
├── desktop-app/
│   ├── SpamApp.java      Java Swing version of the interface
│   └── run.bat
└── docs/
    └── screenshot.png
```

## Limitations

- Spambase was collected in 1999 from emails of HP employees. Words such as `george` and `hp` are strong "not spam" signals in this data only, and modern spam may look different.
- The model was trained on English emails. Text in other languages produces almost all-zero features, so it is usually classified as not spam.
- The model counts words and symbols. It does not understand meaning.

## Deployment

The live demo runs on [Railway](https://railway.com) from the `Dockerfile` in this repository. The server reads the `PORT` environment variable when it is set, and otherwise runs locally on port 8080.

## Credits

`weka.jar` is part of [Weka](https://ml.cms.waikato.ac.nz/weka/) by the University of Waikato, distributed under the GNU GPL v3.


Hopkins, M., Reeber, E., Forman, G., & Suermondt, J. (1999). *Spambase* [Dataset]. UCI Machine Learning Repository. https://doi.org/10.24432/C53G6X
