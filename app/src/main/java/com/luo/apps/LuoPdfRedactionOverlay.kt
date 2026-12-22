package com.luo.apps

internal object LuoPdfRedactionOverlay {
    val installScript = """
        (function () {
          if (window.luoRedaction) return;
          var enabled = false;
          var marks = [];
          var drawing = null;
          var savedSelectionRange = null;
          var selectedImage = null;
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

          function captureSelection() {
            var selection = window.getSelection();
            var range = selection && !selection.isCollapsed && selection.rangeCount
              ? selection.getRangeAt(0)
              : savedSelectionRange;
            if (!range) return null;
            var rects = Array.from(range.getClientRects()).filter(function (rect) {
              return rect.width > 1 && rect.height > 1;
            });
            if (!rects.length) return null;
            var groups = {};
            rects.forEach(function (rect) {
              var hit = pageAt(rect.left + rect.width / 2, rect.top + rect.height / 2);
              if (!hit) return;
              if (!groups[hit.page]) groups[hit.page] = { page: hit.page, rect: hit.rect, rects: [] };
              groups[hit.page].rects.push(rect);
            });
            var pageIds = Object.keys(groups);
            if (pageIds.length !== 1) {
              return { error: "Select text on one page at a time for a permanent edit." };
            }
            var group = groups[pageIds[0]];
            var left = Math.min.apply(null, group.rects.map(function (rect) { return rect.left; }));
            var top = Math.min.apply(null, group.rects.map(function (rect) { return rect.top; }));
            var right = Math.max.apply(null, group.rects.map(function (rect) { return rect.right; }));
            var bottom = Math.max.apply(null, group.rects.map(function (rect) { return rect.bottom; }));
            var element = range.startContainer.nodeType === 1
              ? range.startContainer
              : range.startContainer.parentElement;
            var style = element ? getComputedStyle(element) : null;
            return {
              page: group.page,
              pageWidth: group.rect.width,
              left: clamp((left - group.rect.left) / group.rect.width),
              top: clamp((top - group.rect.top) / group.rect.height),
              right: clamp((right - group.rect.left) / group.rect.width),
              bottom: clamp((bottom - group.rect.top) / group.rect.height),
              replacementText: null,
              fontSizeRatio: style ? parseFloat(style.fontSize) / group.rect.width : 0.02,
              textColor: style ? style.color : "rgb(0, 0, 0)",
              fontFamily: style ? style.fontFamily : "sans-serif",
              bold: style ? (style.fontWeight === "bold" || Number(style.fontWeight) >= 600) : false,
              italic: style ? style.fontStyle.indexOf("italic") !== -1 : false,
              selectedText: range.toString()
            };
          }

          function addSelection(replacementText, nativeEdit) {
            var selected = captureSelection();
            if (!selected) return false;
            if (selected.error) throw new Error(selected.error);
            if (selected.right - selected.left < 0.002 || selected.bottom - selected.top < 0.002) return false;
            selected.replacementText = replacementText === undefined || replacementText === null
              ? null
              : String(replacementText).slice(0, 4000);
            selected.nativeEdit = nativeEdit === true;
            marks.push(selected);
            persist();
            redraw();
            if (window.getSelection) window.getSelection().removeAllRanges();
            savedSelectionRange = null;
            return true;
          }

          function formatSelection(style) {
            var selected = captureSelection();
            if (!selected) return false;
            if (selected.error) throw new Error(selected.error);
            if (!selected.selectedText) return false;
            style = style || {};
            selected.replacementText = selected.selectedText;
            if (Number(style.sizePt) > 0) {
              selected.fontSizeRatio = (Number(style.sizePt) * 4 / 3) / selected.pageWidth;
            }
            if (style.color) selected.textColor = String(style.color);
            var canUseNativeFormatting = !selected.selectedText.match(/[\r\n]/) &&
              (Number(style.sizePt) > 0 || !!style.color) &&
              style.fontFamily === undefined && style.bold === undefined && style.italic === undefined;
            selected.nativeEdit = canUseNativeFormatting;
            selected.nativeFormat = canUseNativeFormatting;
            if (style.fontFamily) selected.fontFamily = String(style.fontFamily);
            if (typeof style.bold === "boolean") selected.bold = style.bold;
            if (typeof style.italic === "boolean") selected.italic = style.italic;
            marks.push(selected);
            persist();
            redraw();
            if (window.getSelection) window.getSelection().removeAllRanges();
            savedSelectionRange = null;
            return true;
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

          document.addEventListener("click", function (event) {
            var image = event.target && event.target.closest ? event.target.closest("img") : null;
            if (!image) return;
            var page = image.closest("[data-odr-space]");
            if (!page) return;
            var images = Array.from(page.querySelectorAll("img"));
            var index = images.indexOf(image);
            var pageId = parseInt(page.getAttribute("data-odr-page"), 10);
            if (index < 0 || !Number.isFinite(pageId)) return;
            document.querySelectorAll("img.luo-pdf-object-selected").forEach(function (item) {
              item.classList.remove("luo-pdf-object-selected"); item.style.outline = "";
            });
            selectedImage = { page: pageId, imageIndex: index };
            image.classList.add("luo-pdf-object-selected");
            image.style.outline = "2px solid #2588ff";
          }, true);
          document.addEventListener("selectionchange", function () {
            var selection = window.getSelection();
            if (selection && !selection.isCollapsed && selection.rangeCount) {
              savedSelectionRange = selection.getRangeAt(0).cloneRange();
            }
          });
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
            currentPageIndex: currentPageIndex,
            selection: function () { return JSON.stringify(captureSelection()); },
            removeSelection: function () { return addSelection(null, true); },
            replaceSelection: function (text) {
              if (!String(text || "").length) return false;
              return addSelection(String(text), true);
            },
            formatSelection: formatSelection,
            selectedImage: function () { return selectedImage ? JSON.stringify(selectedImage) : null; },
            removeSelectedImage: function () {
              if (!selectedImage) return false;
              marks.push({ page: selectedImage.page, imageIndex: selectedImage.imageIndex, nativeImageEdit: true, action: "delete" });
              selectedImage = null; persist(); return true;
            },
            transformSelectedImage: function (dx, dy, scaleX, scaleY) {
              if (!selectedImage) return false;
              marks.push({ page: selectedImage.page, imageIndex: selectedImage.imageIndex, nativeImageEdit: true,
                action: "transform", dx: Number(dx), dy: Number(dy), scaleX: Number(scaleX), scaleY: Number(scaleY) });
              selectedImage = null; persist(); return true;
            },
            replaceSelectedImage: function (data, type) {
              if (!selectedImage || !data || !type) return false;
              marks.push({ page: selectedImage.page, imageIndex: selectedImage.imageIndex, nativeImageEdit: true,
                action: "replace", imageData: String(data), imageType: String(type) });
              selectedImage = null; persist(); return true;
            }
          };
          redraw();
        })();
    """.trimIndent()
}
