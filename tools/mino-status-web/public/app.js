const checkButton = document.querySelector("#checkButton");
const intervalSelect = document.querySelector("#intervalSelect");
const summary = document.querySelector("#summary");
const sources = document.querySelector("#sources");
const rawOutput = document.querySelector("#rawOutput");

let refreshTimer = null;

function formatTime(value) {
  if (!value) return "never";
  return new Intl.DateTimeFormat("vi-VN", {
    dateStyle: "short",
    timeStyle: "medium",
  }).format(new Date(value));
}

function statusBadge(ok) {
  return `<span class="badge ${ok ? "ok" : "bad"}">${ok ? "OK" : "ERROR"}</span>`;
}

function setSummary(state, result) {
  const dotClass = state === "running" ? "running" : result?.ok ? "ok" : result ? "bad" : "idle";
  const title =
    state === "running"
      ? "Checking Mino..."
      : result?.ok
        ? "Extension dang hoat dong"
        : result
          ? "Co loi can xem"
          : "Ready";
  const meta =
    state === "running"
      ? "Dang goi domain, API, chapter va anh doc."
      : result
        ? `Checked ${formatTime(result.checkedAt)} - ${result.categories.filter((item) => item.ok).length}/${result.categories.length} source OK`
        : "Chua co lan check nao trong phien nay.";

  summary.innerHTML = `
    <div class="status-dot ${dotClass}"></div>
    <div>
      <p class="summary-title">${title}</p>
      <p class="summary-meta">${meta}</p>
    </div>
  `;
}

function renderResult(result) {
  rawOutput.textContent = JSON.stringify(result, null, 2);
  setSummary("done", result);

  sources.innerHTML = result.categories
    .map((source) => {
      const sample = [
        source.baseUrl,
        source.sampleBook ? `${source.sampleBook.id} - ${source.sampleBook.title}` : null,
        source.sampleChapter ? `Chapter ${source.sampleChapter.number}` : null,
      ]
        .filter(Boolean)
        .join(" | ");

      const steps = source.steps
        .map(
          (step) => `
            <div class="step">
              <div class="step-name">${step.name}</div>
              <div><span class="step-state ${step.ok ? "ok" : "bad"}">${step.ok ? "OK" : "Fail"}</span></div>
              <div class="step-detail">${step.detail || step.url || ""}</div>
              <div class="step-ms">${typeof step.ms === "number" ? `${step.ms} ms` : ""}</div>
            </div>
          `,
        )
        .join("");

      return `
        <article class="source">
          <header class="source-head">
            <div>
              <h2 class="source-name">${source.name}</h2>
              <p class="source-meta">${sample || source.error || ""}</p>
            </div>
            ${statusBadge(source.ok)}
          </header>
          <div class="steps">${steps}</div>
        </article>
      `;
    })
    .join("");
}

async function runCheck() {
  checkButton.disabled = true;
  checkButton.textContent = "Checking...";
  setSummary("running");

  try {
    const response = await fetch("/api/check", {
      cache: "no-store",
    });
    const result = await response.json();
    renderResult(result);
  } catch (error) {
    const result = {
      checkedAt: new Date().toISOString(),
      ok: false,
      categories: [],
      error: error.message || String(error),
    };
    rawOutput.textContent = JSON.stringify(result, null, 2);
    setSummary("done", result);
    sources.innerHTML = `
      <article class="source">
        <header class="source-head">
          <div>
            <h2 class="source-name">Request failed</h2>
            <p class="source-meta">${result.error}</p>
          </div>
          ${statusBadge(false)}
        </header>
      </article>
    `;
  } finally {
    checkButton.disabled = false;
    checkButton.textContent = "Check now";
  }
}

function updateTimer() {
  if (refreshTimer) clearInterval(refreshTimer);
  const interval = Number(intervalSelect.value);
  if (interval > 0) {
    refreshTimer = setInterval(runCheck, interval);
  }
}

checkButton.addEventListener("click", runCheck);
intervalSelect.addEventListener("change", updateTimer);

runCheck();
