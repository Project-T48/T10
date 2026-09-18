import { injectGlobalWebcomponentCss } from 'Frontend/generated/jar-resources/theme-util.js';

import '@vaadin/vertical-layout/src/vaadin-vertical-layout.js';
import '@vaadin/text-field/src/vaadin-text-field.js';
import '@vaadin/tooltip/src/vaadin-tooltip.js';
import '@vaadin/button/src/vaadin-button.js';
import 'Frontend/generated/jar-resources/disableOnClickFunctions.js';
import '@vaadin/icons/vaadin-iconset.js';
import '@vaadin/icon/src/vaadin-icon.js';
import '@vaadin/horizontal-layout/src/vaadin-horizontal-layout.js';
import '@vaadin/password-field/src/vaadin-password-field.js';
import '@vaadin/checkbox/src/vaadin-checkbox.js';
import '@vaadin/confirm-dialog/src/vaadin-confirm-dialog.js';
import '@vaadin/select/src/vaadin-select.js';
import 'Frontend/generated/jar-resources/selectConnector.js';
import 'Frontend/generated/jar-resources/flow-component-renderer.js';
import 'Frontend/generated/jar-resources/flow-component-directive.js';
import 'lit';
import 'Frontend/generated/jar-resources/lit-renderer.ts';
import 'lit/directives/live.js';
import '@vaadin/text-area/src/vaadin-text-area.js';
import '@vaadin/progress-bar/src/vaadin-progress-bar.js';
import '@vaadin/integer-field/src/vaadin-integer-field.js';
import '@vaadin/number-field/src/vaadin-number-field.js';
import '@vaadin/slider/src/vaadin-slider.js';
import '@vaadin/grid/src/vaadin-grid.js';
import '@vaadin/grid/src/vaadin-grid-column.js';
import '@vaadin/grid/src/vaadin-grid-sorter.js';
import 'Frontend/generated/jar-resources/gridConnector.ts';
import '@vaadin/component-base/src/debounce.js';
import '@vaadin/component-base/src/async.js';
import '@vaadin/grid/src/vaadin-grid-active-item-mixin.js';
import 'Frontend/generated/jar-resources/vaadin-grid-flow-selection-column.js';
import '@vaadin/grid/src/vaadin-grid-column-group.js';
import '@vaadin/context-menu/src/vaadin-context-menu.js';
import 'Frontend/generated/jar-resources/contextMenuConnector.js';
import 'Frontend/generated/jar-resources/contextMenuTargetConnector.js';
import '@vaadin/component-base/src/gestures.js';
import '@vaadin/checkbox-group/src/vaadin-checkbox-group.js';
import '@vaadin/markdown/src/vaadin-markdown.js';
import 'Frontend/generated/jar-resources/vaadin-upload-manager-connector.ts';
import '@vaadin/upload/vaadin-upload-manager.js';
import '@vaadin/upload/src/vaadin-upload.js';
import '@vaadin/upload/src/vaadin-upload-button.js';
import '@vaadin/upload/src/vaadin-upload-file-list.js';
import '@vaadin/upload/src/vaadin-upload-drop-zone.js';
import '@vaadin/common-frontend/ConnectionIndicator.js';
import 'Frontend/generated/jar-resources/ReactRouterOutletElement.tsx';
import 'react-router';
import 'react';

const loadOnDemand = (key) => {
  const pending = [];
  if (key === 'd1a9a2dda661668dba7fda77ca4cb8f5e129ae8ba665bd2515304d6b60ab9ba1') {
    pending.push(import('./chunks/chunk-961957ff8f07d5020b1582fe48c33913a18844dc06535927135429249c6bf94f.js'));
  }
  if (key === 'b9892f4c12e6898cfb6e5e3ddbda069608e7ef5f294d7e6fdc8cb854eb7911e5') {
    pending.push(import('./chunks/chunk-5821cfdf94462babc5de38c30169a946f3e31e2fd319d5638230d238ee83caa0.js'));
  }
  if (key === '78c9ff9bf127b686933ed544f104e09aedfc84b9401c23ac7e9f783b78a5a0df') {
    pending.push(import('./chunks/chunk-ea88309515bd2c27ea21a6acd9397c0234ecb1e84107892e98cc4470fa4ab17b.js'));
  }
  if (key === 'c7a49497d7ef3a5ae6eb0a05a1d7700d1cb00ba90e2a2614fd99b8bc1418acf9') {
    pending.push(import('./chunks/chunk-41379b5a80aa9c140d8bb600b85127d8590352230726461d11046501bd1971bf.js'));
  }
  if (key === '70e4bb626e100050f15a7382a6983d38da50682da879cc047892c5b0b89f0d8c') {
    pending.push(import('./chunks/chunk-961957ff8f07d5020b1582fe48c33913a18844dc06535927135429249c6bf94f.js'));
  }
  if (key === 'ad10e2a305acf959823936eefde76f2e7f1b264c0ac709ecda65044390bb4c7c') {
    pending.push(import('./chunks/chunk-8b331a87c1e19557c9389826985a293276041c1eec14ebc30537aa99a3823f62.js'));
  }
  return Promise.all(pending);
}
window.Vaadin = window.Vaadin || {};
window.Vaadin.Flow = window.Vaadin.Flow || {};
window.Vaadin.Flow.loadOnDemand = loadOnDemand;
window.Vaadin.Flow.resetFocus = () => {
 let ae=document.activeElement;
 while(ae&&ae.shadowRoot) ae = ae.shadowRoot.activeElement;
 return !ae || ae.blur() || ae.focus() || true;
}