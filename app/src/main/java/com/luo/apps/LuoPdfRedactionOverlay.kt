package com.luo.apps

internal object LuoPdfRedactionOverlay {
    val installScript = """
        (function () {
          if (window.luoRedaction) return;
          var enabled = false;
          var marks = [];
          var drawing = null;
          var sessionId = window.location.pathname.split("/")[2] || "default";
          var sessionKey = "luo-redactions:" + sessionId;
          try { marks = JSON.parse(window.localStorage.getItem(sessionKey) || "[]"); } catch (error) { marks = []; }
          function persist() {
            try { window.localStorage.setItem(sessionKey, JSON.stringify(marks)); } catch (error) {}
          }

          function clamp(value) { return Math.max(0, Math.min(1, value)); }
          function frameFor(page) { return page.querySelector(":scope > .pc") || page; }
          function pageAt(x, y) {
            var element = document.elementFromPoint(x, y);
            var page = element && element.closest ? element.closest("[data-odr-space]") : null;
            if (!page) return null;
            var frame = frameFor(page);
            var rect = frame.getBoundingClientRect();
            if (x < rect.left || x > rect.right || y < rect.top || y > rect.bottom) return null;
            var pageId = parseInt(page.getAttribute("data-odr-page"), 10);
            if (!Number.isFinite(pageId)) return null;
            return { page: pageId, rect: rect };
          }

          function layerFor(frame) {
            if (getComputedStyle(frame).position === "static") frame.style.position = "relative";
            var layer = frame.querySelector(":scope > .luo-redaction-layer");
            if (!layer) {
              layer = document.createElement("div");
              layer.className = "luo-redaction-layer";
              layer.style.cssText = "position:absolute;inset:0;z-index:2147483000;pointer-events:none;overflow:hidden;";
              frame.appendChild(layer);
            }
            return layer;
          }

          function addBox(layer, left, top, right, bottom, preview) {
            var box = document.createElement("div");
            box.style.cssText =
              "position:absolute;left:" + (left * 100) + "%;top:" + (top * 100) +
              "%;width:" + ((right - left) * 100) + "%;height:" + ((bottom - top) * 100) +
              "%;background:#000;box-sizing:border-box;border:" + (preview ? "2px dashed #ff5d5d" : "1px solid #000") + ";";
            layer.appendChild(box);
          }

          function redraw() {
            document.querySelectorAll("[data-odr-space]").forEach(function (page) {
              var frame = frameFor(page);
              var layer = layerFor(frame);
              layer.innerHTML = "";
              var pageId = parseInt(page.getAttribute("data-odr-page"), 10);
              marks.filter(function (mark) { return mark.page === pageId; }).forEach(function (mark) {
                addBox(layer, mark.left, mark.top, mark.right, mark.bottom, false);
              });
              if (drawing && drawing.page === pageId) {
                addBox(
                  layer,
                  Math.min(drawing.x0, drawing.x1),
                  Math.min(drawing.y0, drawing.y1),
                  Math.max(drawing.x0, drawing.x1),
                  Math.max(drawing.y0, drawing.y1),
                  true
                );
              }
            });
          }

          function down(event) {
            if (!enabled || event.button !== 0) return;
            var hit = pageAt(event.clientX, event.clientY);
            if (!hit) return;
            event.preventDefault();
            event.stopPropagation();
            drawing = {
              page: hit.page,
              rect: hit.rect,
              x0: clamp((event.clientX - hit.rect.left) / hit.rect.width),
              y0: clamp((event.clientY - hit.rect.top) / hit.rect.height),
              x1: clamp((event.clientX - hit.rect.left) / hit.rect.width),
              y1: clamp((event.clientY - hit.rect.top) / hit.rect.height)
            };
            redraw();
          }

          function move(event) {
            if (!enabled || !drawing) return;
            event.preventDefault();
            event.stopPropagation();
            drawing.x1 = clamp((event.clientX - drawing.rect.left) / drawing.rect.width);
            drawing.y1 = clamp((event.clientY - drawing.rect.top) / drawing.rect.height);
            redraw();
          }

          function up(event) {
            if (!enabled || !drawing) return;
            event.preventDefault();
            event.stopPropagation();
            drawing.x1 = clamp((event.clientX - drawing.rect.left) / drawing.rect.width);
            drawing.y1 = clamp((event.clientY - drawing.rect.top) / drawing.rect.height);
            var left = Math.min(drawing.x0, drawing.x1);
            var top = Math.min(drawing.y0, drawing.y1);
            var right = Math.max(drawing.x0, drawing.x1);
            var bottom = Math.max(drawing.y0, drawing.y1);
            if (right - left >= 0.003 && bottom - top >= 0.003) {
              marks.push({ page: drawing.page, left: left, top: top, right: right, bottom: bottom });
              persist();
            }
            drawing = null;
            redraw();
          }

          function currentPageIndex() {
            var visible = Array.from(document.querySelectorAll("[data-odr-space]"));
            if (!visible.length || !window.odr || !odr.annotation) return -1;
            var center = window.innerHeight / 2;
            var selected = null;
            var bestDistance = Number.POSITIVE_INFINITY;
            visible.forEach(function (page) {
              var rect = frameFor(page).getBoundingClientRect();
              var distance = center < rect.top ? rect.top - center : (center > rect.bottom ? center - rect.bottom : 0);
              if (distance < bestDistance) {
                bestDistance = distance;
                selected = page;
              }
            });
            if (!selected) return -1;
            var sourceId = parseInt(selected.getAttribute("data-odr-page"), 10);
            var order = odr.annotation.getPages();
            return order.findIndex(function (item) { return Number(item.page) === sourceId; });
          }

          document.addEventListener("pointerdown", down, true);
          document.addEventListener("pointermove", move, true);
          document.addEventListener("pointerup", up, true);
          document.addEventListener("pointercancel", function () { drawing = null; redraw(); }, true);
          window.addEventListener("resize", redraw);
          window.addEventListener("scroll", redraw, true);
          new MutationObserver(function (records) {
            var pageTreeChanged = records.some(function (record) {
              var nodes = Array.from(record.addedNodes).concat(Array.from(record.removedNodes));
              return nodes.some(function (node) {
                return node.nodeType === 1 &&
                  (node.matches("[data-odr-space]") || !!node.querySelector("[data-odr-space]"));
              });
            });
            if (pageTreeChanged) redraw();
          }).observe(document.documentElement, { childList: true, subtree: true });

          window.luoRedaction = {
            toggle: function (value) {
              enabled = typeof value === "boolean" ? value : !enabled;
              document.body.style.cursor = enabled ? "crosshair" : "";
              return enabled;
            },
            get: function () { return JSON.stringify(marks); },
            clear: function () { marks = []; drawing = null; persist(); redraw(); },
            count: function () { return marks.length; },
            enabled: function () { return enabled; },
            currentPageIndex: currentPageIndex
          };
          redraw();
        })();
    """.trimIndent()
}
