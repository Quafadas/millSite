// Searches the API docs from Protosearch's search box, and lists the results below the pages it finds.
(() => {
  const scriptUrl = document.currentScript.src

  function element(tag, className, text) {
    const e = document.createElement(tag)
    if (className) e.className = className
    if (text) e.textContent = text
    return e
  }

  function renderResult({ fields }) {
    const link = element("a", "", `${fields.kind} ${fields.signature}`)
    link.href = new URL(`../api/${fields.link}`, scriptUrl)
    const result = element("div", "api-result")
    result.append(link, element("div", "api-owner", fields.owner))
    return result
  }

  document.addEventListener("DOMContentLoaded", () => {
    const input = document.getElementById("search-modal-input")
    const pages = document.getElementById("search-modal-content-body")
    if (!input || !pages) return

    // The pages can fill the screen, so link to the API results from the top
    const jump = element("a", "api-jump")
    jump.href = "#api-search-results"
    jump.hidden = true
    const results = element("section")
    results.id = "api-search-results"
    pages.before(jump)
    pages.after(results)
    jump.addEventListener("click", (event) => {
      event.preventDefault()
      results.scrollIntoView()
    })

    function show(hits) {
      jump.hidden = hits.length === 0
      jump.textContent = `API results (${hits.length}) ↓`
      results.replaceChildren(...(hits.length ? [element("h2", "", "API"), ...hits.map(renderResult)] : []))
    }

    // Only load the index once someone searches
    let worker
    function search(flush) {
      if (!worker) {
        worker = new Worker(new URL("worker.js?index=apiIndex", scriptUrl))
        worker.onmessage = (event) => show(event.data || [])
      }
      worker.postMessage({ query: input.value, size: 10, highlightFields: [], flush })
    }
    input.addEventListener("focus", () => worker || search(false))
    input.addEventListener("input", () => search(false))
    input.addEventListener("keydown", (event) => event.key === "Enter" && search(true))
  })
})()
