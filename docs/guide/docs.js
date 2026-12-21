// The pages work without this file. It adds copy buttons, table filters and the current section in the menu.

// Sections that moved out of language.html keep their old links.
const moved = {
  "data-types.html": ["enums", "records", "tuples", "patterns"],
  "library.html": ["library", "formats", "characters", "collections", "linq"],
  "troubleshooting.html": ["editor", "csharp", "migration"],
};
const id = location.hash.slice(1);
if (location.pathname.endsWith("language.html") && !document.getElementById(id)) {
  for (const [page, ids] of Object.entries(moved)) if (ids.includes(id)) location.replace(page + location.hash);
}

const menu = document.querySelector(".menu details");
if (matchMedia("(max-width: 60rem)").matches) menu.open = false;

for (const pre of document.querySelectorAll("article pre")) {
  if (!navigator.clipboard) break;
  const box = document.createElement("div");
  box.className = "code";
  pre.replaceWith(box);
  const button = document.createElement("button");
  button.type = "button";
  button.textContent = "Copy";
  button.addEventListener("click", async () => {
    try {
      await navigator.clipboard.writeText(pre.textContent);
      button.textContent = "Copied";
    } catch {
      button.textContent = "Copy failed";
    }
    setTimeout(() => { button.textContent = "Copy"; }, 1500);
  });
  box.append(pre, button);
}

// API reference and error table: hide the rows, tables and headings that do not match.
const tables = [...document.querySelectorAll("table.api, table.lookup")];
if (tables.length) {
  const label = document.createElement("label");
  label.className = "filter";
  label.textContent = tables[0].matches(".api") ? "Find a function, event or type" : "Find an error";
  const input = document.createElement("input");
  input.type = "search";
  label.append(input);
  const none = document.createElement("p");
  none.setAttribute("role", "status");
  const first = tables[0].closest(".scroll");
  // Above the first heading that belongs to a filtered table
  let anchor = first;
  if (tables[0].matches(".api")) while (anchor && anchor.tagName !== "H2") anchor = anchor.previousElementSibling;
  anchor.before(label, none);

  const groups = tables.map(table => {
    const parts = [table.closest(".scroll")];
    if (table.matches(".api")) {
      let p = parts[0].previousElementSibling;
      while (p && p.tagName === "P") { parts.push(p); p = p.previousElementSibling; }
      if (p && p.tagName === "H3") parts.push(p);
    }
    const title = parts.at(-1).tagName === "H3" ? parts.at(-1).textContent : "";
    return {parts, rows: [...table.tBodies[0].rows].map(row => ({row, text: (title + "." + row.textContent).toLowerCase()}))};
  });
  input.addEventListener("input", () => {
    const words = input.value.toLowerCase().split(/[\s.]+/).filter(Boolean);
    let shown = 0;
    for (const g of groups) {
      let any = 0;
      for (const {row, text} of g.rows) {
        row.hidden = !words.every(w => text.includes(w));
        if (!row.hidden) any++;
      }
      for (const part of g.parts) part.hidden = !any;
      shown += any;
    }
    none.textContent = shown || !words.length ? "" : "No match. Try part of a name, such as item or redstone.";
  });
}

const links = new Map([...document.querySelectorAll(".toc a")].map(a => [a.hash.slice(1), a]));
const heads = [...document.querySelectorAll("article h2[id], article h3[id]")].filter(h => links.has(h.id));
const mark = () => {
  let now = null;
  for (const h of heads) if (!h.hidden && h.getBoundingClientRect().top < 120) now = h;
  for (const [key, a] of links) a.classList.toggle("here", now !== null && key === now.id);
};
if (heads.length) {
  addEventListener("scroll", mark, {passive: true});
  mark();
}
