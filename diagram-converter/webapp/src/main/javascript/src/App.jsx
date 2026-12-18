/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
import {
  Component,
  lazy,
  Suspense,
  useState,
  useEffect,
  useLayoutEffect,
  useRef,
  useCallback,
} from "react";

import {
  Button,
  Checkbox,
  Input,
  Alert,
  Stepper,
  StepperStep,
} from "@camunda/design-system";

// Carbon icons → lucide-react equivalents:
//   Launch → ExternalLink, Close → X (rest keep their names)
import {
  Download,
  ExternalLink,
  X,
  Settings,
  ChevronDown,
  ChevronUp,
  ChevronLeft,
  ChevronRight,
} from "lucide-react";
import DropZone from "./DropZone";
import FileItem from "./FileItem";
import AnalysisErrors from "./AnalysisErrors";
import FileResultsTable from "./FileResultsTable";
import {
  FINDINGS_TABLE_HEADER,
  SEVERITY_ORDER,
  buildFindingsRows,
  getAnalysisErrors,
  getHighestSeverity,
  getSeverityStyleKey,
  summarizeFindings,
} from "./findings";
import FindingsSection from "./FindingsSection";
import { parseFormSchema } from "./formSchema";
import { getPreviewType } from "./modelType";
import requestReviewBpmn from "./examples/request-review.bpmn?raw";
import {
  SUPPORTED_PLATFORM_VERSIONS,
  DEFAULT_PLATFORM_VERSION,
  getPlatformVersionAriaLabel,
} from "./platformVersions";

const DmnPreview = lazy(() => import("./DmnPreview"));
const FormPreview = lazy(() => import("./FormPreview"));
const EXAMPLE_FILE = new File([requestReviewBpmn], "request-review.bpmn", {
  type: "application/xml",
});

// Combined batch actions send the files selected for that action plus the
// config fields in a single multipart request.
// The server accepts at most MAX_MULTIPART_PARTS parts total (mirrors
// server.tomcat.max-part-count in application.yaml, which is where the
// server-side FILE_COUNT_LIMIT_EXCEEDED error originates; keep the two in
// sync if that value ever changes). createFormData() always appends
// FIXED_FORM_FIELD_COUNT non-file fields (platformVersion + the 6 default
// config options); filename preservation and an uploaded expression mappings
// file each add a part only when enabled.
const MAX_MULTIPART_PARTS = 100;
const FIXED_FORM_FIELD_COUNT = 7;
const MAX_BATCH_FILES = MAX_MULTIPART_PARTS - FIXED_FORM_FIELD_COUNT;

const LOCAL_CONVERTER_DOCS_URL =
  "https://docs.camunda.io/docs/guides/migrating-from-camunda-7/migration-tooling/diagram-converter/#local-web-application";
const INVALID_DIAGRAM_MESSAGE_PREFIX =
  "The uploaded file is not a valid BPMN or DMN file.";
const INVALID_FORM_MESSAGE =
  "The uploaded .form file is not a valid JSON form.";
const ALREADY_CONVERTED_MESSAGE_PREFIX =
  "This diagram is already a Camunda 8 diagram";
const INVALID_EXPRESSION_MAPPINGS_MESSAGE_PREFIX =
  "The uploaded expression mappings file is not valid.";
const INVALID_EXPRESSION_MAPPINGS_MESSAGE =
  "The uploaded expression mappings file is not valid. Upload a JSON file exported by the converter or a JSON object of Camunda 7 to Camunda 8 expressions, or remove the file and try again.";

// Known, sanitized server messages. Checked before any Content-Type handling,
// because the server may label plain-text bodies with the requested type.
function safePlainTextErrorMessage(status, message) {
  if (status === 400 && message.startsWith(INVALID_DIAGRAM_MESSAGE_PREFIX)) {
    return message;
  }
  if (status === 400 && message === INVALID_FORM_MESSAGE) {
    return message;
  }
  // The server appends parser details; show a fixed, actionable message instead.
  if (
    status === 400 &&
    message.startsWith(INVALID_EXPRESSION_MAPPINGS_MESSAGE_PREFIX)
  ) {
    return INVALID_EXPRESSION_MAPPINGS_MESSAGE;
  }
  if (status === 422 && message.startsWith(ALREADY_CONVERTED_MESSAGE_PREFIX)) {
    return ALREADY_CONVERTED_MESSAGE_PREFIX;
  }
  return null;
}

class PreviewErrorBoundary extends Component {
  state = { hasError: false };

  static getDerivedStateFromError() {
    return { hasError: true };
  }

  componentDidCatch(error) {
    console.error(`${this.props.previewName} preview failed to load:`, error);
  }

  render() {
    return this.state.hasError ? this.props.fallback : this.props.children;
  }
}

function useAccessibleModal(
  isOpen,
  dialogRef,
  setIsOpen,
  onEscape
) {
  useLayoutEffect(() => {
    if (!isOpen) return undefined;

    const dialogEl = dialogRef.current;
    const opener = document.activeElement;
    const previousBodyOverflow = document.body.style.overflow;
    document.body.style.overflow = "hidden";

    const focusableSelector =
      'a[href], button:not([disabled]), input:not([disabled]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])';

    function getFocusable() {
      return dialogEl ? Array.from(dialogEl.querySelectorAll(focusableSelector)) : [];
    }

    const initialFocusTarget = getFocusable()[0] || dialogEl;
    initialFocusTarget?.focus();

    function handleKeyDown(e) {
      if (e.key === "Escape") {
        e.stopPropagation();
        if (onEscape) onEscape();
        else setIsOpen(false);
        return;
      }
      if (e.key !== "Tab" || !dialogEl) return;

      const items = getFocusable();
      if (items.length === 0) {
        e.preventDefault();
        dialogEl.focus();
        return;
      }

      const first = items[0];
      const last = items[items.length - 1];
      const active = document.activeElement;
      const isInsideDialog = dialogEl.contains(active);

      if (e.shiftKey && (active === first || !isInsideDialog)) {
        e.preventDefault();
        last.focus();
      } else if (!e.shiftKey && (active === last || !isInsideDialog)) {
        e.preventDefault();
        first.focus();
      }
    }

    document.addEventListener("keydown", handleKeyDown, true);

    return () => {
      document.removeEventListener("keydown", handleKeyDown, true);
      document.body.style.overflow = previousBodyOverflow;
      if (opener instanceof HTMLElement && document.contains(opener)) {
        opener.focus();
      }
    };
  }, [isOpen, dialogRef, setIsOpen, onEscape]);
}

function App() {
  const baseUrl = ""; // Change this to "http://localhost:8080" if you want to play with it locally by using npm run dev

  const [step, setStep] = useState(0);
  const [files, setFiles] = useState([]);
  const [fileResults, setFileResults] = useState([]);
  const [validFiles, setValidFiles] = useState([]);
  const [isPreviewOpen, setIsPreviewOpen] = useState(false);
  const [previewFileIndex, setPreviewFileIndex] = useState(null);
  const [previewLoading, setPreviewLoading] = useState(false);
  const [previewType, setPreviewType] = useState(null);
  const [previewModelXml, setPreviewModelXml] = useState("");
  const [bpmnPreviewReady, setBpmnPreviewReady] = useState(false);
  const [previewFormSchema, setPreviewFormSchema] = useState(null);
  const [previewFormError, setPreviewFormError] = useState("");
  const [previewDiagramError, setPreviewDiagramError] = useState(false);
  const [previewDmnError, setPreviewDmnError] = useState("");
  const [previewCheckJson, setPreviewCheckJson] = useState([]);
  const [previewFileName, setPreviewFileName] = useState("");
  const [selectedFindingElementId, setSelectedFindingElementId] = useState(null);
  const [findingScrollRequest, setFindingScrollRequest] = useState(0);
  const [findingFocusRequest, setFindingFocusRequest] = useState(0);

  const [previewTableHeader, setPreviewTableHeader] = useState([]);
  const [previewTableRows, setPreviewTableRows] = useState([]);
  const [hiddenSeverities, setHiddenSeverities] = useState(() => new Set());

  const [downloadError, setDownloadError] = useState(null);
  const [downloadErrorTitle, setDownloadErrorTitle] = useState("");

  const [platformVersion, setPlatformVersion] = useState(DEFAULT_PLATFORM_VERSION);

  const [showConfig, setShowConfig] = useState(false);
  const versionSegmentedRef = useRef(null);
  const findingSummaryRef = useRef(null);
  const bpmnPreviewRef = useRef(null);
  const bpmnViewerRef = useRef(null);
  const selectedFindingElementIdRef = useRef(null);
  const selectedMarkerElementIdRef = useRef(null);
  const previewDialogRef = useRef(null);
  const previewRequestIdRef = useRef(0);
  const previewedResultRef = useRef(null);

  const closePreview = useCallback(() => {
    previewRequestIdRef.current += 1;
    setPreviewLoading(false);
    setBpmnPreviewReady(false);
    setIsPreviewOpen(false);
  }, [setBpmnPreviewReady, setIsPreviewOpen, setPreviewLoading]);
  const addFilesHeadingRef = useRef(null);
  const focusAddFilesAfterResetRef = useRef(false);
  const batchGenerationRef = useRef(0);

  function handleVersionKeyDown(event) {
    const navigationKeys = [
      "ArrowRight",
      "ArrowDown",
      "ArrowLeft",
      "ArrowUp",
      "Home",
      "End",
    ];
    if (!navigationKeys.includes(event.key)) return;

    event.preventDefault();

    const currentIndex = SUPPORTED_PLATFORM_VERSIONS.findIndex(
      ({ value }) => value === platformVersion
    );
    if (currentIndex < 0) return;

    const versionCount = SUPPORTED_PLATFORM_VERSIONS.length;
    let nextIndex;
    if (event.key === "ArrowRight" || event.key === "ArrowDown") {
      nextIndex = (currentIndex + 1) % versionCount;
    } else if (event.key === "ArrowLeft" || event.key === "ArrowUp") {
      nextIndex = (currentIndex - 1 + versionCount) % versionCount;
    } else if (event.key === "Home") {
      nextIndex = 0;
    } else {
      nextIndex = versionCount - 1;
    }

    setPlatformVersion(SUPPORTED_PLATFORM_VERSIONS[nextIndex].value);
    versionSegmentedRef.current?.querySelectorAll("button")[nextIndex]?.focus();
  }

  useAccessibleModal(
    isPreviewOpen,
    previewDialogRef,
    setIsPreviewOpen,
    closePreview
  );

  useLayoutEffect(() => {
    if (step !== 0 || !focusAddFilesAfterResetRef.current) return;
    focusAddFilesAfterResetRef.current = false;
    addFilesHeadingRef.current?.focus();
  }, [step]);

  const allDone = fileResults.length > 0 && fileResults.every(r => r.status !== 'uploading');
  const fileFindingEntries = files.map((file, index) => {
    const result = fileResults[index] || {};
    const findingRows = buildFindingsRows(result.checkResponseJson);
    return {
      file,
      index,
      result,
      findingRows,
      analysisErrorCount: getAnalysisErrors(result.checkResponseJson).length,
      highestSeverity: getHighestSeverity(findingRows),
    };
  });
  const analyzedFiles = fileFindingEntries
    .filter(({ result }) => result.checkResponseJson != null)
    .map(({ file }) => file);
  const filesByPriority = [...fileFindingEntries].sort((left, right) => {
    const leftHasFindings = left.findingRows.length > 0;
    const rightHasFindings = right.findingRows.length > 0;
    if (leftHasFindings !== rightHasFindings) {
      return leftHasFindings ? -1 : 1;
    }

    const leftPriority = left.highestSeverity === null
      ? SEVERITY_ORDER.length
      : SEVERITY_ORDER.indexOf(left.highestSeverity);
    const rightPriority = right.highestSeverity === null
      ? SEVERITY_ORDER.length
      : SEVERITY_ORDER.indexOf(right.highestSeverity);
    return leftPriority - rightPriority || left.index - right.index;
  });
  const displayedFileEntries = allDone ? filesByPriority : fileFindingEntries;
  const batchFindings = allDone
    ? fileFindingEntries.flatMap((entry) => entry.findingRows)
    : [];
  const batchSummary = summarizeFindings(batchFindings);
  const filesWithAnalysisErrors = allDone
    ? fileFindingEntries.filter((entry) => entry.analysisErrorCount > 0).length
    : 0;
  const totalFindings = batchSummary.total;
  const currentPreviewResult =
    previewFileIndex === null ? null : fileResults[previewFileIndex];
  const nextFileWithFindingsIndex =
    previewFileIndex === null
      ? -1
      : fileResults.findIndex(
          (result, index) =>
            index > previewFileIndex &&
            buildFindingsRows(result?.checkResponseJson).length > 0
        );

  const [configOptions, setConfigOptions] = useState({
    defaultJobType: "camunda-7-job",
    keepJobTypeBlank: false,
    alwaysUseDefaultJobType: false,
    addDataMigrationExecutionListener: false,
    dataMigrationExecutionListenerJobType: "migrator",
    appendDocumentationOnlyTaskAndWarning: false,
    preserveOriginalFilename: false,
  });

  const [expressionMappingsFile, setExpressionMappingsFile] = useState(null);
  const expressionMappingsInputRef = useRef(null);

  const batchFileLimit =
    MAX_BATCH_FILES -
    (configOptions.preserveOriginalFilename ? 1 : 0) -
    (expressionMappingsFile ? 1 : 0);
  // Warn a bit before the hard limit so users can trim the batch (or switch to
  // the local converter) before a combined download fails outright.
  const batchFileWarningThreshold = Math.round(batchFileLimit * 0.9);

  // Locates a finding's element in the rendered BPMN diagram: scrolls it
  // into view, applies bpmn-js's own selection outline, and layers an
  // extra `finding-selected` marker so the row ↔ element relationship is
  // visible even once the built-in selection outline fades. No-ops when
  // the diagram isn't ready or the element can't be found (e.g. a stale
  // reference), preserving the existing graceful fallback behavior.
  const selectFindingElement = useCallback((elementId) => {
    if (!elementId || elementId === '-') return;
    const viewer = bpmnViewerRef.current;
    if (!viewer) return;

    try {
      const elementRegistry = viewer.get('elementRegistry');
      const element = elementRegistry.get(elementId);
      if (!element) return;

      const canvas = viewer.get('canvas');
      if (selectedMarkerElementIdRef.current && selectedMarkerElementIdRef.current !== elementId) {
        canvas.removeMarker(selectedMarkerElementIdRef.current, 'finding-selected');
      }
      canvas.addMarker(elementId, 'finding-selected');
      selectedMarkerElementIdRef.current = elementId;
      canvas.scrollToElement(element);
      viewer.get('selection').select(element);
      selectedFindingElementIdRef.current = elementId;
      setSelectedFindingElementId(elementId);
      setFindingScrollRequest((request) => request + 1);
    } catch (error) {
      console.error("Unable to locate finding element in the diagram:", error);
    }
  }, []);

  useEffect(() => {
    if (
      !isPreviewOpen ||
      previewType !== "bpmn" ||
      previewDiagramError ||
      !previewModelXml
    ) {
      return;
    }

    const previewContainer = bpmnPreviewRef.current;
    if (!previewContainer) return;

    let isActive = true;
    let viewer;
    let eventBus;
    let handleSelectionChanged;
    let handleElementClick;
    let handleFindingElementKeyDown;
    let handleViewboxChanged;
    let overlays;
    let handleElementHover;
    let handlePointerLeave;
    let activeFindingOverlayId;
    let activeFindingOverlayLink;

    import("bpmn-js/lib/NavigatedViewer")
      .then(({ default: BpmnJS }) => {
        if (!isActive) return;

        viewer = new BpmnJS({ container: previewContainer });
        return viewer.importXML(previewModelXml).then(() => {
          if (!isActive) return;

          const canvas = viewer.get("canvas");
          const elementRegistry = viewer.get("elementRegistry");
          canvas.zoom("fit-viewport");

          const elementsWithMessages = (
            Array.isArray(previewCheckJson) ? previewCheckJson : []
          )
            .flatMap((item) =>
              Array.isArray(item?.results) ? item.results : []
            )
            .filter(
              (element) =>
                Array.isArray(element?.messages) &&
                element.messages.length > 0
            );

          elementsWithMessages.forEach((element) => {
            if (element.elementId && elementRegistry.get(element.elementId)) {
              const severityStyleKey = getSeverityStyleKey(
                getHighestSeverity(element.messages)
              );
              canvas.addMarker(
                element.elementId,
                `highlight-${severityStyleKey}`
              );
            }
          });

          const selectedElementId = selectedFindingElementIdRef.current;
          if (selectedElementId) {
            const selectedElement = viewer
              .get("elementRegistry")
              .get(selectedElementId);
            if (selectedElement) {
              canvas.addMarker(selectedElementId, "finding-selected");
              canvas.scrollToElement(selectedElement);
              viewer.get("selection").select(selectedElement);
              selectedMarkerElementIdRef.current = selectedElementId;
            } else {
              selectedFindingElementIdRef.current = null;
              setSelectedFindingElementId(null);
            }
          }

          bpmnViewerRef.current = viewer;
          eventBus = viewer.get("eventBus");
          overlays = viewer.get("overlays");
          const updateFindingOverlayPosition = (link) => {
            if (!link?.isConnected) return;

            const previewBounds = previewContainer.getBoundingClientRect();
            link.style.maxWidth = `${Math.max(0, previewBounds.width)}px`;
            link.style.transform = "";
            const linkBounds = link.getBoundingClientRect();
            const maxLeft = Math.max(
              previewBounds.left,
              previewBounds.right - linkBounds.width
            );
            const maxTop = Math.max(
              previewBounds.top,
              previewBounds.bottom - linkBounds.height
            );
            const left = Math.min(
              Math.max(linkBounds.left, previewBounds.left),
              maxLeft
            );
            const top = Math.min(
              Math.max(linkBounds.top, previewBounds.top),
              maxTop
            );
            const offsetX = left - linkBounds.left;
            const offsetY = top - linkBounds.top;

            if (offsetX || offsetY) {
              link.style.transform = `translate(${offsetX}px, ${offsetY}px)`;
            }
          };
          handleViewboxChanged = () =>
            updateFindingOverlayPosition(activeFindingOverlayLink);
          eventBus.on("canvas.viewbox.changed", 100, handleViewboxChanged);
          handleSelectionChanged = ({ newSelection }) => {
            const selectedElement =
              Array.isArray(newSelection) && newSelection.length === 1
                ? newSelection[0]
                : null;
            const elementId = selectedElement?.id;
            const hasFindings = previewTableRows.some(
              (row) => row.elementId === elementId && elementId !== "-"
            );

            try {
              const previousMarkerElementId =
                selectedMarkerElementIdRef.current;
              if (
                !hasFindings ||
                !viewer.get("elementRegistry").get(elementId)
              ) {
                if (previousMarkerElementId) {
                  canvas.removeMarker(
                    previousMarkerElementId,
                    "finding-selected"
                  );
                }
                selectedMarkerElementIdRef.current = null;
                selectedFindingElementIdRef.current = null;
                setSelectedFindingElementId(null);
                return;
              }

              if (
                previousMarkerElementId &&
                previousMarkerElementId !== elementId
              ) {
                canvas.removeMarker(
                  previousMarkerElementId,
                  "finding-selected"
                );
              }
              if (previousMarkerElementId !== elementId) {
                canvas.addMarker(elementId, "finding-selected");
              }
              selectedMarkerElementIdRef.current = elementId;
              selectedFindingElementIdRef.current = elementId;
              setSelectedFindingElementId(elementId);
            } catch (error) {
              console.error(
                "Unable to synchronize the selected finding with the diagram:",
                error
              );
            }
          };
          eventBus.on("selection.changed", handleSelectionChanged);

          const findingsByElementId = new Map();
          previewTableRows.forEach((row) => {
            if (!row.elementId || row.elementId === "-") return;

            const findings = findingsByElementId.get(row.elementId) || [];
            findings.push(row);
            findingsByElementId.set(row.elementId, findings);
          });
          findingsByElementId.forEach((findings, elementId) => {
            const element = elementRegistry.get(elementId);
            const graphics = element && elementRegistry.getGraphics(element);
            if (!graphics) return;

            const resultLabel =
              findings.length === 1 ? "check result" : "check results";
            const elementName =
              element.businessObject?.name ||
              element.name ||
              findings[0]?.elementName ||
              elementId;
            graphics.setAttribute("tabindex", "0");
            graphics.setAttribute("role", "button");
            graphics.setAttribute(
              "aria-label",
              `Show ${findings.length} ${resultLabel} for ${elementName}`
            );
            graphics.setAttribute("data-finding-element-id", elementId);
          });

          const navigateToFindings = (elementId, focusFindings = false) => {
            selectFindingElement(elementId);
            if (focusFindings) {
              setFindingFocusRequest((request) => request + 1);
            }
            document
              .getElementById("findings-table")
              ?.scrollIntoView?.({ block: "start" });
          };
          handleElementClick = ({ element }) => {
            if (findingsByElementId.has(element?.id)) {
              navigateToFindings(element.id);
            }
          };
          eventBus.on("element.click", handleElementClick);

          handleFindingElementKeyDown = (event) => {
            if (event.key !== "Enter" && event.key !== " ") return;
            const elementId = event.target
              ?.closest?.("[data-finding-element-id]")
              ?.getAttribute("data-finding-element-id");
            if (!elementId) return;

            event.preventDefault();
            navigateToFindings(elementId, true);
          };
          previewContainer.addEventListener(
            "keydown",
            handleFindingElementKeyDown
          );

          handleElementHover = ({ element }) => {
            if (activeFindingOverlayId) {
              overlays.remove(activeFindingOverlayId);
              activeFindingOverlayId = null;
              activeFindingOverlayLink = null;
            }

            const elementId = element?.id;
            const findings = elementId
              ? findingsByElementId.get(elementId)
              : null;
            if (!findings?.length) return;

            const link = document.createElement("a");
            const elementName =
              element.businessObject?.name || element.name || elementId;
            const resultLabel =
              findings.length === 1 ? "check result" : "check results";
            link.href = "#findings-table";
            link.className = "bpmn-finding-details-link";
            link.textContent = `View details (${findings.length})`;
            link.setAttribute(
              "aria-label",
              `View ${findings.length} ${resultLabel} for ${elementName}`
            );
            link.addEventListener("click", (event) => {
              event.preventDefault();
              navigateToFindings(elementId, event.detail === 0);
            });

            activeFindingOverlayLink = link;
            activeFindingOverlayId = overlays.add(element, {
              position: { top: -8, right: 0 },
              html: link,
              scale: false,
            });
            updateFindingOverlayPosition(link);
          };
          eventBus.on("element.hover", handleElementHover);

          // Keep the link visible when moving from the shape onto its overlay.
          handlePointerLeave = () => {
            if (!activeFindingOverlayId) return;
            overlays.remove(activeFindingOverlayId);
            activeFindingOverlayId = null;
            activeFindingOverlayLink = null;
          };
          previewContainer.addEventListener("pointerleave", handlePointerLeave);
          setBpmnPreviewReady(true);
        });
      })
      .catch((error) => {
        if (isActive) {
          console.error("Unable to render BPMN preview:", error);
          setPreviewDiagramError(true);
        }
      });

    return () => {
      isActive = false;
      if (eventBus && handleSelectionChanged) {
        eventBus.off("selection.changed", handleSelectionChanged);
      }
      if (eventBus && handleElementClick) {
        eventBus.off("element.click", handleElementClick);
      }
      if (eventBus && handleElementHover) {
        eventBus.off("element.hover", handleElementHover);
      }
      if (eventBus && handleViewboxChanged) {
        eventBus.off("canvas.viewbox.changed", handleViewboxChanged);
      }
      if (handleFindingElementKeyDown) {
        previewContainer.removeEventListener(
          "keydown",
          handleFindingElementKeyDown
        );
      }
      if (handlePointerLeave) {
        previewContainer.removeEventListener(
          "pointerleave",
          handlePointerLeave
        );
      }
      if (activeFindingOverlayId && overlays) {
        overlays.remove(activeFindingOverlayId);
      }
      bpmnViewerRef.current = null;
      selectedMarkerElementIdRef.current = null;
      viewer?.destroy();
    };
  }, [
    isPreviewOpen,
    previewType,
    previewDiagramError,
    previewModelXml,
    previewCheckJson,
    previewTableRows,
    selectFindingElement,
  ]);

  function zoomBpmnPreview(direction) {
    const viewer = bpmnViewerRef.current;
    if (!viewer) return;

    viewer.get("zoomScroll").stepZoom(direction);
  }

  function fitBpmnPreview() {
    const viewer = bpmnViewerRef.current;
    if (!viewer) return;

    viewer.get("canvas").zoom("fit-viewport");
  }

  useEffect(() => {
    if (!allDone || totalFindings === 0) return;
    const timer = setTimeout(() => {
      const el = findingSummaryRef.current?.querySelector('button');
      if (el && el === document.activeElement) el.blur();
    }, 0);
    return () => clearTimeout(timer);
  }, [allDone, totalFindings]);


  function createFormData(files) {
    const formData = new FormData();

    // Normalize to an array (you can pass a single file or an array of files)
    const fileArray = Array.isArray(files) ? files : [files];

    fileArray.forEach((file) => {
      // Append each file, optionally using indexed keys if needed
      formData.append("file", file);
    });

    // Target Camunda 8 platform version chosen by the user. Sent on /check,
    // /convert and /convertBatch so the backend converts for the right target.
    if (platformVersion) formData.append("platformVersion", platformVersion);

    if (configOptions.defaultJobType !== undefined)
      formData.append("defaultJobType", configOptions.defaultJobType);

    if (configOptions.keepJobTypeBlank !== undefined)
      formData.append("keepJobTypeBlank", configOptions.keepJobTypeBlank);

    if (configOptions.alwaysUseDefaultJobType !== undefined)
      formData.append("alwaysUseDefaultJobType", configOptions.alwaysUseDefaultJobType);

    if (configOptions.addDataMigrationExecutionListener !== undefined)
      formData.append("addDataMigrationExecutionListener", configOptions.addDataMigrationExecutionListener);

    if (configOptions.dataMigrationExecutionListenerJobType !== undefined)
      formData.append("dataMigrationExecutionListenerJobType", configOptions.dataMigrationExecutionListenerJobType);
    if (configOptions.appendDocumentationOnlyTaskAndWarning !== undefined)
      formData.append(
        "appendDocumentationOnlyTaskAndWarning",
        configOptions.appendDocumentationOnlyTaskAndWarning
      );
    if (configOptions.preserveOriginalFilename)
      formData.append("preserveOriginalFilename", configOptions.preserveOriginalFilename);
    // Camunda 7 -> Camunda 8 expression translations, replacing the automatic
    // transformation of matching expressions on /check, /convert and /convertBatch.
    if (expressionMappingsFile)
      formData.append("expressionMappings", expressionMappingsFile);
    return formData;
  }

  function updateFileResult(idx, result, batchGeneration) {
    if (batchGenerationRef.current !== batchGeneration) return;

    setFileResults((prevResults) => {
      if (batchGenerationRef.current !== batchGeneration) return prevResults;
      const updated = [...prevResults];
      updated[idx] = result;
      return updated;
    });
  }

  // Plain-language message for a failed fetch() call itself (offline, DNS
  // failure, CORS, connection reset, etc.) as opposed to a non-2xx response,
  // which is handled by responseErrorMessage.
  function networkErrorMessage() {
    return "Could not reach the server. Check your connection and try again.";
  }

  // Runs analyze (/check) and convert (/convert) for a single file, updating
  // fileResults as each phase completes. Used both for the initial batch
  // upload and for retrying a single failed file, so failures never affect
  // sibling rows and a retry only reprocesses the file it targets.
  async function processFile(file, idx, batchGeneration) {
    const isCurrentBatch = () => batchGenerationRef.current === batchGeneration;
    const formData = createFormData(file);

    let originalModelXml;
    try {
      originalModelXml = await file.text();
      if (!isCurrentBatch()) return null;
    } catch {
      const result = {
        status: "error",
        errorMessage: "The file could not be read. Please try again.",
        originalModelXml: "",
        checkResponseJson: null,
      };
      updateFileResult(idx, result, batchGeneration);
      return result;
    }

    let checkResponse;
    try {
      checkResponse = await fetch(baseUrl + "/check", {
        body: formData,
        method: "POST",
        headers: {
           "Accept": "application/json"
        },
      });
      if (!isCurrentBatch()) return null;
    } catch {
      const result = {
        status: "error",
        errorMessage: networkErrorMessage(),
        originalModelXml: originalModelXml,
        checkResponseJson: null,
      };
      updateFileResult(idx, result, batchGeneration);
      return result;
    }

    if (!checkResponse.ok) {
      const result = {
        status: "error",
        errorMessage: await responseErrorMessage(
          checkResponse,
          `Analysis failed (HTTP ${checkResponse.status})`
        ),
        originalModelXml: originalModelXml,
        checkResponseJson: null,
      };
      updateFileResult(idx, result, batchGeneration);
      return result;
    }

    let checkResponseJson;
    try {
      checkResponseJson = await checkResponse.json();
      if (!isCurrentBatch()) return null;
    } catch {
      const result = {
        status: "error",
        errorMessage: "The analysis response could not be read. Please try again.",
        originalModelXml: originalModelXml,
        checkResponseJson: null,
      };
      updateFileResult(idx, result, batchGeneration);
      return result;
    }

    let result = {
      status: "uploading",
      originalModelXml: originalModelXml,
      checkResponseJson: checkResponseJson,
    };
    updateFileResult(idx, result, batchGeneration);

    let convertResponse;
    try {
      convertResponse = await fetch(baseUrl + "/convert", {
        body: formData,
        method: "POST",
      });
      if (!isCurrentBatch()) return null;
    } catch {
      result = {
        status: "error",
        errorMessage: networkErrorMessage(),
        originalModelXml: originalModelXml,
        checkResponseJson: checkResponseJson,
      };
      updateFileResult(idx, result, batchGeneration);
      return result;
    }

    // Prefer filename* over Spring's encoded filename= fallback.
    let filename = "downloaded-model.bpmn"; // Default filename

    const contentDisposition = convertResponse.headers.get("Content-Disposition");
    if (contentDisposition) {
      const extendedMatch = contentDisposition.match(
        /(?:^|;)\s*filename\*\s*=\s*(?:UTF-8'[^']*')?["']?([^"';]*)["']?/i
      );
      const match =
        extendedMatch ??
        contentDisposition.match(
          /(?:^|;)\s*filename\s*=\s*["']?([^"';]*)["']?/i
        );
      if (match) {
        filename = decodeURIComponent(match[1]);
      }
    }

    if (!convertResponse.ok) {
      result = {
        status: "error",
        errorMessage: await responseErrorMessage(
          convertResponse,
          `Conversion failed (HTTP ${convertResponse.status})`
        ),
        originalModelXml: originalModelXml,
        checkResponseJson: checkResponseJson,
      };
      updateFileResult(idx, result, batchGeneration);
      return result;
    }

    let blob;
    try {
      blob = await convertResponse.blob();
      if (!isCurrentBatch()) return null;
    } catch {
      result = {
        status: "error",
        errorMessage: "The converted file could not be read. Please try again.",
        originalModelXml: originalModelXml,
        checkResponseJson: checkResponseJson,
      };
      updateFileResult(idx, result, batchGeneration);
      return result;
    }

    result = {
      status: "success",
      originalModelXml: originalModelXml,
      checkResponseJson: checkResponseJson,
      convertedFileBlob: blob,
      filename
    };

    updateFileResult(idx, result, batchGeneration);
    return result;
  }

  async function analyzeAndConvert() {
    const batchGeneration = batchGenerationRef.current;
    setStep(2);
    setFileResults(files.map(() => ({ status: "uploading" })));

    const uploadResults = await Promise.all(
      files.map((file, idx) => processFile(file, idx, batchGeneration))
    );

    if (batchGenerationRef.current !== batchGeneration) return;

    const newValidFiles = files.filter(
      (_, idx) => uploadResults[idx].status === "success"
    );
    setValidFiles(newValidFiles);
  }

  // Reprocesses only the file at `idx`. Other rows (completed or failed) are
  // left untouched. ZIP, CSV, JSON and the results-page XLSX use successful
  // conversions; the summary XLSX uses files with a successful analysis.
  async function retryFile(idx) {
    const batchGeneration = batchGenerationRef.current;
    const file = files[idx];
    updateFileResult(idx, { status: "uploading" }, batchGeneration);

    const result = await processFile(file, idx, batchGeneration);
    if (batchGenerationRef.current !== batchGeneration) return;

    setValidFiles((prevValidFiles) => {
      if (batchGenerationRef.current !== batchGeneration) return prevValidFiles;
      const withoutFile = prevValidFiles.filter((f) => f !== file);
      return result.status === "success" ? [...withoutFile, file] : withoutFile;
    });
  }

  // Returns to the configure step without discarding the uploaded files or
  // their previous results, so users can adjust options and re-run without
  // re-uploading.
  function backToConfigure() {
    setStep(0);
  }

  // Starts a fresh batch: clears the uploaded files, all per-file results and
  // any lingering download error before returning to the configure step.
  function startNewBatch() {
    batchGenerationRef.current += 1;
    focusAddFilesAfterResetRef.current = true;
    setFiles([]);
    setFileResults([]);
    setValidFiles([]);
    setPreviewFileIndex(null);
    previewedResultRef.current = null;
    setHiddenSeverities(new Set());
    setDownloadError(null);
    setDownloadErrorTitle("");
    setStep(0);
  }

  async function responseErrorMessage(response, fallback) {
    if (response.status >= 500) return fallback;

    let message;
    try {
      message = (await response.text()).trim();
    } catch {
      return fallback;
    }
    if (!message) return fallback;

    const safeMessage = safePlainTextErrorMessage(response.status, message);
    if (safeMessage) return safeMessage;

    const contentType = response.headers.get("Content-Type") || "";
    if (!contentType.includes("application/json")) return fallback;

    try {
      const errorBody = JSON.parse(message);
      switch (errorBody.errorCode) {
        case "FILE_COUNT_LIMIT_EXCEEDED":
          return "Too many files at once. Remove some files and try again.";
        case "FILE_SIZE_LIMIT_EXCEEDED":
          return "The uploaded file is too large. Choose a smaller file and try again.";
        case "MULTIPART_ERROR":
          return "The uploaded files could not be processed.";
        default:
          return fallback;
      }
    } catch (error) {
      if (!(error instanceof SyntaxError)) throw error;
      return fallback;
    }
  }

  function buildErrorMessage(errorBody) {
    switch (errorBody.errorCode) {
      case "FILE_COUNT_LIMIT_EXCEEDED":
        return <>
          Too many files at once. Remove some files and try again.
          {" "}To convert larger sets,{" "}
          <a href={LOCAL_CONVERTER_DOCS_URL}
            target="_blank" rel="noopener noreferrer">run the diagram converter locally</a>.
        </>;
      case "FILE_SIZE_LIMIT_EXCEEDED":
        return "The uploaded files are too large. Choose smaller files and try again.";
      default:
        return "Download failed. Try again.";
    }
  }

  async function handleDownloadResponse(filename, response, title) {
    if (!response.ok) {
      let errorMessage = "Download failed. Try again.";
      const contentType = response.headers?.get?.("Content-Type") || "";
      if (response.status < 500 && typeof response.text !== "function") {
        try {
          const errorBody = await response.json();
          errorMessage = buildErrorMessage(errorBody);
        } catch {
          // Keep the generic message when a JSON error body cannot be read.
        }
      } else if (response.status < 500) {
        try {
          const responseMessage = (await response.text()).trim();
          const safeMessage =
            responseMessage && safePlainTextErrorMessage(response.status, responseMessage);
          if (safeMessage) {
            errorMessage = safeMessage;
          } else if (responseMessage && contentType.includes("application/json")) {
            errorMessage = buildErrorMessage(JSON.parse(responseMessage));
          }
        } catch {
          // Keep the generic message when the error body cannot be read or parsed.
        }
      }
      setDownloadErrorTitle(title);
      setDownloadError(errorMessage);
      return;
    }
    setDownloadError(null);
    await download1(filename, response);
  }

  async function downloadXLS(filesToDownload = validFiles) {
    const formData = createFormData(filesToDownload);
    await handleDownloadResponse("analysis.xlsx",
      await fetch(baseUrl + "/check", {
        body: formData,
        method: "POST",
        headers: {
          Accept:
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        },
      }),
      "XLSX download failed"
    );
  }
  async function downloadCSV() {
    const formData = createFormData(validFiles);
    await handleDownloadResponse("analysis.csv",
      await fetch(baseUrl + "/check", {
        body: formData,
        method: "POST",
        headers: {
          Accept: "text/csv",
        },
      }),
      "CSV download failed"
    );
  }
  async function downloadJSON() {
    const formData = createFormData(validFiles);
    await handleDownloadResponse("analysis-results.json",
      await fetch(baseUrl + "/check", {
        body: formData,
        method: "POST",
        headers: {
          Accept: "application/vnd.camunda.analysis+json",
        },
      }),
      "JSON download failed"
    );
  }
  async function downloadExpressions() {
    const formData = createFormData(validFiles);
    await handleDownloadResponse("expressions.json",
      await fetch(baseUrl + "/check", {
        body: formData,
        method: "POST",
        headers: {
          Accept: "application/vnd.camunda.expressions+json",
        },
      }),
      "Expressions download failed"
    );
  }
  async function downloadZIP() {
    const formData = createFormData(validFiles);
    await handleDownloadResponse("converted-models.zip",
      await fetch(baseUrl + "/convertBatch", {
        body: formData,
        method: "POST",
      }),
      "ZIP download failed"
    );
  }

  const previewFileAt = useCallback(async (index, preserveSelection = false) => {
    const file = files[index];
    const response = fileResults[index];
    if (!file || !response) return;

    const requestId = ++previewRequestIdRef.current;
    setBpmnPreviewReady(false);
    previewedResultRef.current = response;
    const modelType = getPreviewType(file.name, response.originalModelXml);
    const checkResponseJson = response.checkResponseJson ?? [];

    setPreviewFileIndex(index);
    setPreviewFileName(file.name);
    setPreviewType(modelType);
    setPreviewCheckJson(checkResponseJson);
    setPreviewTableHeader(FINDINGS_TABLE_HEADER);
    setPreviewTableRows(buildFindingsRows(checkResponseJson));
    setPreviewModelXml("");
    setPreviewFormSchema(null);
    setPreviewFormError("");
    setPreviewDiagramError(false);
    setPreviewDmnError("");
    if (!preserveSelection) {
      setSelectedFindingElementId(null);
      selectedFindingElementIdRef.current = null;
      selectedMarkerElementIdRef.current = null;
    }
    setPreviewLoading(true);
    setIsPreviewOpen(true);

    try {
      const previewContent =
        response.convertedFileBlob &&
        ["bpmn", "dmn", "form"].includes(modelType)
          ? await response.convertedFileBlob.text()
          : response.originalModelXml || "";

      if (requestId !== previewRequestIdRef.current) return;

      if (modelType === "form") {
        const { schema, error } = parseFormSchema(previewContent);
        setPreviewFormSchema(schema);
        setPreviewFormError(error);
      } else {
        setPreviewModelXml(previewContent);
      }
    } catch (error) {
      if (requestId !== previewRequestIdRef.current) return;

      console.error("Unable to read preview content:", error);
      if (modelType === "form") {
        setPreviewFormError("The form preview content could not be read.");
      } else if (modelType === "dmn") {
        setPreviewDmnError("The DMN preview content could not be read.");
      } else if (modelType === "bpmn") {
        setPreviewDiagramError(true);
      }
    } finally {
      if (requestId === previewRequestIdRef.current) {
        setPreviewLoading(false);
      }
    }
  }, [files, fileResults, setBpmnPreviewReady]);

  useEffect(() => {
    if (!isPreviewOpen || previewFileIndex === null) return;

    const response = fileResults[previewFileIndex];
    if (!response || response === previewedResultRef.current) return;

    void previewFileAt(previewFileIndex, true);
  }, [fileResults, isPreviewOpen, previewFileIndex, previewFileAt]);

  async function download(response) {
    let filename = response.filename;
    let blob = response.convertedFileBlob;
    doDownload(filename, blob);
  }

  async function download1(filename, response) {
    doDownload(filename, await response.blob());
  }

  async function doDownload(filename, blob) {
    const url = URL.createObjectURL(blob);

    // Create and trigger download link
    const a = document.createElement("a");
    a.href = url;
    a.download = filename;
    document.body.appendChild(a);
    a.click();
    document.body.removeChild(a);

    // Clean up the object URL
    URL.revokeObjectURL(url);
  }

  return (
    <div className="container">
      <div className="pageContent" inert={isPreviewOpen}>
      <div className="whiteBox hero">
        <h1>Camunda Migration Analyzer &amp; Diagram Converter</h1>
        <p>
          Convert BPMN, DMN, and Camunda Form files to Camunda 8 and see what needs attention.
        </p>
        <div className="heroMeta">
          <a href="https://docs.camunda.io/docs/guides/migrating-from-camunda-7/migration-tooling/diagram-converter/"
            rel="noopener noreferrer" target="_blank">
            Documentation
          </a>
          <a href="https://github.com/camunda/camunda-7-to-8-migration-tooling/releases"
            rel="noopener noreferrer" target="_blank">
            Download local version
          </a>
          <a href="https://legal.camunda.com/licensing-and-other-legal-terms#trial-and-free"
            rel="noopener noreferrer" target="_blank">
            Legal &amp; privacy
          </a>
        </div>
      </div>
      <div className="whiteBox centered">
        <div className="progressindicators">
          <Stepper currentStep={step === 0 ? 0 : 1} aria-label="Conversion steps">
            <StepperStep>Configure</StepperStep>
            <StepperStep>Results</StepperStep>
          </Stepper>
        </div>


        {step === 0 && (
          <>
            <section className="flowStep">
              <div className="flowStepHeader">
                <span className="flowStepNumber">A</span>
                <h2 ref={addFilesHeadingRef} tabIndex={-1}>Add files</h2>
              </div>
              <p>Upload BPMN, DMN, or Camunda Form files to analyze and convert.</p>
              <p className="uploadGuidance">
                Batch actions (ZIP download, XLSX/CSV/JSON reports) support up to {batchFileLimit} files.
                Files are processed by Camunda&apos;s hosted service. To convert more files or keep
                sensitive models private,{" "}
                <a href={LOCAL_CONVERTER_DOCS_URL} target="_blank" rel="noopener noreferrer">
                  run the converter locally
                </a>.
              </p>
              <div className="fileUploadBox">
                <DropZone
                  onFiles={(files) => {
                    setFiles((prevFiles) => [...prevFiles, ...files]);
                  }}
                />
                {files.length >= batchFileWarningThreshold && (
                  <Alert
                    variant="warning"
                    title={
                      files.length > batchFileLimit
                        ? `Batch limit exceeded (${batchFileLimit} max, ${files.length} added)`
                        : files.length === batchFileLimit
                        ? `Batch limit reached (${batchFileLimit} files)`
                        : `Approaching the batch limit (${files.length} of ${batchFileLimit} files)`
                    }
                    description={
                      <>
                        Combined ZIP and analysis-report downloads support up to{" "}
                        {batchFileLimit} files. Remove some files, or{" "}
                        <a href={LOCAL_CONVERTER_DOCS_URL} target="_blank" rel="noopener noreferrer">
                          run the diagram converter locally
                        </a>{" "}
                        to convert this batch.
                      </>
                    }
                    className="uploadLimitNotice"
                  />
                )}
                {files.map((file, idx) => (
                  <FileItem
                    key={file.name + "-" + idx}
                    name={file.name}
                    status="edit"
                    onDelete={() => {
                      setFiles((prevFiles) =>
                        prevFiles.filter((prevFile) => prevFile !== file)
                      );
                    }}
                  />
                ))}
                {(files.length === 0 || files.includes(EXAMPLE_FILE)) && (
                  <div className="mt-4 flex flex-wrap items-center gap-2">
                    {files.length === 0 && (
                      <>
                        <span>No diagram to upload?</span>
                        <Button
                          type="button"
                          size="sm"
                          variant="secondary"
                          onClick={() => {
                            setFiles((currentFiles) =>
                              currentFiles.length === 0 ? [EXAMPLE_FILE] : currentFiles
                            );
                            addFilesHeadingRef.current?.focus();
                          }}
                        >
                          Load example
                        </Button>
                      </>
                    )}
                    <Button
                      type="button"
                      size="sm"
                      variant="ghost"
                      onClick={() => doDownload(EXAMPLE_FILE.name, EXAMPLE_FILE)}
                    >
                      Download example BPMN
                    </Button>
                  </div>
                )}
              </div>
            </section>

            <section className="flowStep">
              <div className="flowStepHeader">
                <span className="flowStepNumber">B</span>
                <h2>Configure conversion</h2>
              </div>
              <p>Choose the Camunda 8 version to convert to.</p>
              <div
                ref={versionSegmentedRef}
                className="versionSegmented"
                role="radiogroup"
                aria-label="Target Camunda 8 version"
                onKeyDown={handleVersionKeyDown}
              >
                {SUPPORTED_PLATFORM_VERSIONS.map((version) => (
                  <button
                    key={version.value}
                    type="button"
                    role="radio"
                    aria-label={getPlatformVersionAriaLabel(version)}
                    aria-checked={platformVersion === version.value}
                    tabIndex={platformVersion === version.value ? 0 : -1}
                    className={
                      "versionSegment" +
                      (platformVersion === version.value
                        ? " versionSegment--selected"
                        : "")
                    }
                    onClick={() => setPlatformVersion(version.value)}
                  >
                    <span className="versionSegmentNumber">{version.label}</span>
                    {version.hint && (
                      <span className="versionSegmentHint">{version.hint}</span>
                    )}
                  </button>
                ))}
              </div>

              <fieldset
                className="flex flex-col gap-2 rounded-md border bg-background p-4"
                style={{ marginTop: "1.5rem" }}
              >
                <legend className="px-1 text-sm font-medium text-foreground">
                  Output filenames
                </legend>
                <label className="flex items-center gap-2">
                  <Checkbox
                    id="preserveOriginalFilename"
                    checked={configOptions.preserveOriginalFilename}
                    aria-describedby="preserveOriginalFilenameHint"
                    onCheckedChange={(checked) =>
                      setConfigOptions((prev) => ({
                        ...prev,
                        preserveOriginalFilename: checked === true,
                      }))
                    }
                  />
                  <span>Use the uploaded file names</span>
                </label>
                <p id="preserveOriginalFilenameHint" className="configOptionHint">
                  {configOptions.preserveOriginalFilename
                    ? "Individual downloads and ZIP entries use the uploaded file name, for example order.bpmn."
                    : "Individual downloads and ZIP entries use a prefixed name, for example converted-c8-order.bpmn."}
                </p>
              </fieldset>

              <form className="configBox" style={{ marginTop: "1.5rem" }} onSubmit={(e) => e.preventDefault()}>
                <button
                  type="button"
                  className="configToggle"
                  aria-expanded={showConfig}
                  onClick={() => setShowConfig((prev) => !prev)}
                >
                  <span className="configToggleLabel">
                    <Settings />
                    Advanced options
                  </span>
                  {showConfig ? <ChevronUp /> : <ChevronDown />}
                </button>
              {showConfig && (
                  <fieldset className="flex flex-col gap-2 rounded-md border bg-background p-4">
                    <legend className="px-1 text-sm font-medium text-foreground">
                      Advanced options
                    </legend>
                    <label className="flex items-center gap-2">
                      <Checkbox
                        id="appendDocumentationOnlyTaskAndWarning"
                        checked={configOptions.appendDocumentationOnlyTaskAndWarning}
                        aria-describedby="appendDocumentationOnlyTaskAndWarningHint"
                        onCheckedChange={(checked) =>
                          setConfigOptions((prev) => ({
                            ...prev,
                            appendDocumentationOnlyTaskAndWarning: checked === true,
                          }))
                        }
                      />
                      <span>Append WARNING and TASK findings to BPMN documentation</span>
                    </label>
                    <p
                      id="appendDocumentationOnlyTaskAndWarningHint"
                      className="configOptionHint"
                    >
                      Appends findings with WARNING or TASK severity to the documentation of each
                      BPMN element, so you can act on them in the Modeler.
                      REVIEW and INFO messages are left out.
                    </p>
                    <div className="form-spacer" />
                    <label className="flex items-center gap-2">
                      <Checkbox
                        id="addDataMigrationExecutionListener"
                        checked={configOptions.addDataMigrationExecutionListener}
                        aria-describedby="addDataMigrationExecutionListenerHint"
                        onCheckedChange={(checked) =>
                          setConfigOptions((prev) => ({
                            ...prev,
                            addDataMigrationExecutionListener: checked === true,
                          }))
                        }
                      />
                      <span>Add data migration execution listener</span>
                    </label>
                    <p id="addDataMigrationExecutionListenerHint" className="configOptionHint">
                      Adds an execution listener to blank start events so the Camunda 7 Data
                      Migrator can track migrated instances.
                    </p>
                    <div className="flex flex-col gap-1">
                      <label htmlFor="dataMigrationExecutionListenerJobType" className="text-sm font-medium">
                        Execution listener job type
                      </label>
                      <Input
                        id="dataMigrationExecutionListenerJobType"
                        value={configOptions.dataMigrationExecutionListenerJobType}
                        disabled={!configOptions.addDataMigrationExecutionListener}
                        aria-describedby="dataMigrationExecutionListenerJobTypeHint"
                        onChange={(e) =>
                          setConfigOptions((prev) => ({
                            ...prev,
                            dataMigrationExecutionListenerJobType: e.target.value,
                          }))
                        }
                      />
                      <p id="dataMigrationExecutionListenerJobTypeHint" className="configOptionHint">
                        Job type used by the listener. Available when "Add data migration
                        execution listener" is selected.
                      </p>
                    </div>
                    <div className="form-spacer" />
                    <label className="flex items-center gap-2">
                      <Checkbox
                        id="keepJobTypeBlank"
                        checked={configOptions.keepJobTypeBlank}
                        aria-describedby="keepJobTypeBlankHint"
                        onCheckedChange={(checked) =>
                          setConfigOptions((prev) => ({
                            ...prev,
                            keepJobTypeBlank: checked === true,
                          }))
                        }
                      />
                      <span>Keep job type blank</span>
                    </label>
                    <p id="keepJobTypeBlankHint" className="configOptionHint">
                      Leaves the job type empty on converted delegates so you can set it
                      yourself after conversion.
                    </p>
                    <div className="form-spacer" />
                    <label className="flex items-center gap-2">
                      <Checkbox
                        id="alwaysUseDefaultJobType"
                        checked={configOptions.alwaysUseDefaultJobType}
                        disabled={configOptions.keepJobTypeBlank}
                        aria-describedby="alwaysUseDefaultJobTypeHint"
                        onCheckedChange={(checked) =>
                          setConfigOptions((prev) => ({
                            ...prev,
                            alwaysUseDefaultJobType: checked === true,
                          }))
                        }
                      />
                      <span>Always use default job type</span>
                    </label>
                    <p id="alwaysUseDefaultJobTypeHint" className="configOptionHint">
                      Fills every delegate's job type with the default value below, for
                      example to route all delegates to one job worker such as the Camunda 7
                      Adapter. Available when "Keep job type blank" is cleared.
                    </p>
                    <div className="flex flex-col gap-1">
                      <label htmlFor="defaultJobType" className="text-sm font-medium">
                        Default job type
                      </label>
                      <Input
                        id="defaultJobType"
                        value={configOptions.defaultJobType}
                        disabled={configOptions.keepJobTypeBlank}
                        aria-describedby="defaultJobTypeHint"
                        onChange={(e) =>
                          setConfigOptions((prev) => ({
                            ...prev,
                            defaultJobType: e.target.value,
                          }))
                        }
                      />
                      <p id="defaultJobTypeHint" className="configOptionHint">
                        Job type applied when "Always use default job type" is selected.
                        Available when "Keep job type blank" is cleared.
                      </p>
                    </div>
                    <div className="form-spacer" />
                    <div className="flex flex-col gap-1">
                      <label htmlFor="expressionMappings" className="text-sm font-medium">
                        Expression mappings (JSON)
                      </label>
                      <div className="flex items-center gap-2">
                        <input
                          id="expressionMappings"
                          className="text-sm"
                          ref={expressionMappingsInputRef}
                          type="file"
                          accept=".json,application/json"
                          aria-describedby="expressionMappingsHint"
                          onChange={(e) =>
                            setExpressionMappingsFile(e.target.files?.[0] ?? null)
                          }
                        />
                        {expressionMappingsFile && (
                          <Button
                            type="button"
                            variant="secondary"
                            size="sm"
                            onClick={() => {
                              setExpressionMappingsFile(null);
                              if (expressionMappingsInputRef.current)
                                expressionMappingsInputRef.current.value = "";
                            }}
                          >
                            Remove
                          </Button>
                        )}
                      </div>
                      <p id="expressionMappingsHint" className="configOptionHint">
                        Replaces matching Camunda 7 expressions with your own Camunda 8
                        translations instead of transforming them automatically. Use the
                        "Download expressions" file from a previous run, fill in the missing
                        translations, and upload it here.
                      </p>
                    </div>
                  </fieldset>
              )}
              </form>
            </section>

            <div className="convertAction">
              <Button
                variant="default"
                size="lg"
                onClick={analyzeAndConvert}
                disabled={files.length === 0}
              >
                Analyze and convert to Camunda<span className="ctaVersion">&nbsp;{platformVersion}</span>
              </Button>
            </div>
          </>
        )}

        {step === 2 && (
          <>
            <div className="resultsNav">
              <Button variant="secondary" size="sm" onClick={backToConfigure}>
                Back to configure
              </Button>
              <Button variant="secondary" size="sm" onClick={startNewBatch}>
                Start a new batch
              </Button>
            </div>
            <section>
              <h2 className="sectionHeading">Converted files</h2>
              <p>
                Download files converted to Camunda 8 individually or as one ZIP
                file. Use the eye icon to preview analysis findings for each file;
                BPMN and DMN files also render a diagram, and forms show a form
                preview. In a preview, use Previous and Next to move through the
                batch, or Next with findings to skip files without findings.
              </p>
              {allDone && analyzedFiles.length > 0 && (
                <div
                  ref={findingSummaryRef}
                  className={`findingSummary${batchSummary.needsAction > 0 ? " findingSummary-actionRequired" : ""}`}
                  role="status"
                  aria-labelledby="finding-summary-heading"
                  aria-live="polite"
                  aria-atomic="true"
                >
                  <div className="findingSummaryContent">
                    <div>
                      <h3 id="finding-summary-heading">Findings summary</h3>
                      <p className="findingSummaryTotal">
                        {totalFindings === 0
                          ? "No findings were reported."
                          : `${totalFindings} finding${totalFindings !== 1 ? "s" : ""} detected for Camunda ${platformVersion}.`}
                      </p>
                      <dl className="findingSummaryCounts">
                        <div>
                          <dt>Needs action (WARNING and TASK)</dt>
                          <dd>{batchSummary.needsAction}</dd>
                        </div>
                        <div>
                          <dt>Needs verification (REVIEW)</dt>
                          <dd>{batchSummary.needsVerification}</dd>
                        </div>
                        <div>
                          <dt>No follow-up (INFO)</dt>
                          <dd>{batchSummary.noFollowUp}</dd>
                        </div>
                        {batchSummary.unclassified > 0 && (
                          <div>
                            <dt>Unrecognized severity</dt>
                            <dd>{batchSummary.unclassified}</dd>
                          </div>
                        )}
                      </dl>
                      {filesWithAnalysisErrors > 0 && (
                        <p className="findingSummaryAnalysisErrors">
                          {filesWithAnalysisErrors === 1
                            ? "1 file could not be fully analyzed."
                            : `${filesWithAnalysisErrors} files could not be fully analyzed.`}{" "}
                          Open the file preview to see the analysis errors.
                        </p>
                      )}
                    </div>
                    {totalFindings > 0 && (
                      <Button
                        variant="secondary"
                        size="sm"
                        onClick={() => downloadXLS(analyzedFiles)}
                      >
                        Download XLSX
                      </Button>
                    )}
                  </div>
                </div>
              )}
              <FileResultsTable
                resetKey={files}
                rows={displayedFileEntries.map(
                  ({
                    file,
                    index,
                    result: r,
                    findingRows,
                    highestSeverity,
                    analysisErrorCount,
                  }) => {
                    const modelType = getPreviewType(
                      file.name,
                      r.originalModelXml
                    );
                    const isForm = modelType === "form";
                    return {
                      id: `${file.name}-${index}`,
                      name: file.name,
                      status: r.status,
                      isChecked: r.checkResponseJson != null,
                      isConverted: r.convertedFileBlob != null,
                      findingCount: findingRows.length,
                      analysisErrorCount,
                      highestSeverity,
                      previewAction: () => previewFileAt(index),
                      previewTitle: isForm
                        ? `Preview form for ${file.name}`
                        : `Preview analysis findings for ${file.name}`,
                      downloadAction: () => download(r),
                      error:
                        r.status === "error"
                          ? r.errorMessage || "File processing failed"
                          : "",
                      onRetry:
                        r.status === "error" ? () => retryFile(index) : undefined,
                    };
                  }
                )}
              />
              {downloadError && (
                <Alert
                  variant="destructive"
                  title={downloadErrorTitle}
                  description={downloadError}
                  dismissible
                  onDismiss={() => setDownloadError(null)}
                  className="download-error-notification"
                />
              )}
              <Button
                variant="default"
                size="lg"
                onClick={downloadZIP}
                disabled={validFiles.length === 0}
              >
                <Download />
                Download all converted files as ZIP
              </Button>
            </section>
            <hr />

            <section>
              <h2 className="sectionHeading">Analysis results</h2>
              <p>Download the analysis results for all successfully converted files:</p>
              <div className="download-options">
                <div className="download-row">
                  <Button
                    variant="default"
                    size="default"
                    onClick={() => downloadXLS()}
                    disabled={validFiles.length === 0}
                  >
                    <Download />
                    Download XLSX
                  </Button>
                  <p>
                    Excel workbook with all findings, ready to review and share.
                  </p>
                </div>
                <div className="download-row">
                  <Button
                    variant="secondary"
                    size="default"
                    onClick={downloadCSV}
                    disabled={validFiles.length === 0}
                  >
                    <Download />
                    Download CSV
                  </Button>
                  <p>
                    Plain-text findings to import into other tools.
                  </p>
                </div>
                <div className="download-row">
                  <Button
                    variant="secondary"
                    size="default"
                    onClick={downloadJSON}
                    disabled={validFiles.length === 0}
                  >
                    <Download />
                    Download JSON
                  </Button>
                  <p>
                    Machine-readable findings, for example as input for
                    AI-assisted migration tooling.
                  </p>
                </div>
                <div className="download-row">
                  <Button
                    variant="secondary"
                    size="default"
                    onClick={downloadExpressions}
                    disabled={validFiles.length === 0}
                  >
                    <Download />
                    Download expressions
                  </Button>
                  <p>
                    All expressions without duplicates. Translate the missing ones, manually
                    or with AI, and upload the file as expression mappings.
                  </p>
                </div>
              </div>
              <p>
                Learn more about the findings in the{" "}
                <a href="https://docs.camunda.io/docs/guides/migrating-from-camunda-7/migration-tooling/#migration-analyzer" target="_blank" rel="noopener noreferrer">
                  documentation
                </a>
                .
              </p>
            </section>
            <hr />

            <section>
              <h2 className="sectionHeading">Next steps</h2>
              <p>
                Continue your Camunda 7 to 8 migration with the step-by-step
                migration guide.
              </p>
              <Button variant="secondary" size="lg" asChild>
                <a
                  href="https://docs.camunda.io/docs/guides/migrating-from-camunda-7/migration-journey/?utm_source=analyzer"
                  target="_blank"
                  rel="noopener noreferrer"
                >
                  <ExternalLink />
                  Open migration guide
                </a>
              </Button>
            </section>
          </>
        )}
      </div>
      </div>

{isPreviewOpen && (
  <div className="modal-backdrop">
    <div
      className="modal"
      role="dialog"
      aria-modal="true"
      aria-labelledby="previewDialogTitle"
      tabIndex={-1}
      ref={previewDialogRef}
    >
      <div className="modal-header">
        <div className="left">
        <h2 id="previewDialogTitle">
          {previewFileName ? `Preview: ${previewFileName}` : "Preview"}
        </h2>
        </div>
        <div>
          <Button
            variant="ghost"
            size="sm"
            onClick={closePreview}
          >
            <X />
            Close
          </Button>
        </div>
      </div>

      <nav className="preview-navigation" aria-label="File preview navigation">
        <Button
          variant="secondary"
          size="sm"
          onClick={() => previewFileAt(previewFileIndex - 1)}
          disabled={previewFileIndex === 0}
        >
          <ChevronLeft aria-hidden="true" />
          Previous file
        </Button>
        <span className="preview-position" aria-live="polite" aria-atomic="true">
          {previewFileIndex + 1} of {files.length}
        </span>
        <Button
          variant="secondary"
          size="sm"
          onClick={() => previewFileAt(previewFileIndex + 1)}
          disabled={previewFileIndex === files.length - 1}
        >
          Next file
          <ChevronRight aria-hidden="true" />
        </Button>
        <Button
          variant="secondary"
          size="sm"
          onClick={() => previewFileAt(nextFileWithFindingsIndex)}
          disabled={nextFileWithFindingsIndex === -1}
        >
          Next with findings
        </Button>
      </nav>

      {currentPreviewResult?.status === "error" && (
        <Alert
          variant="destructive"
          title="File processing failed"
          description={
            currentPreviewResult.errorMessage || "File processing failed."
          }
        />
      )}
      {currentPreviewResult?.status === "uploading" &&
        currentPreviewResult.checkResponseJson == null && (
          <p className="preview-loading" role="status">
            File analysis is still in progress.
          </p>
        )}
      {currentPreviewResult?.checkResponseJson == null &&
        currentPreviewResult?.status !== "error" &&
        currentPreviewResult?.status !== "uploading" && (
          <Alert
            variant="destructive"
            title="Analysis unavailable"
            description="Analysis did not return findings for this file."
          />
        )}
      <AnalysisErrors
        errors={getAnalysisErrors(currentPreviewResult?.checkResponseJson)}
      />

      {previewLoading ? (
        <p className="preview-loading" role="status">
          Loading preview…
        </p>
      ) : (
        <>
          {(previewType === "bpmn" ||
            previewType === "dmn" ||
            previewType === "other") && (
            <>
              {previewType === "bpmn" && !previewDiagramError && (
                <div className="bpmn-preview">
                  <div className="bpmn-preview-toolbar">
                    <div
                      className="bpmn-preview-controls"
                      role="group"
                      aria-label="BPMN diagram zoom controls"
                    >
                      <Button
                        type="button"
                        size="sm"
                        aria-label="Zoom out"
                        onClick={() => zoomBpmnPreview(-1)}
                        disabled={!bpmnPreviewReady}
                      >
                        Zoom out
                      </Button>
                      <Button
                        type="button"
                        size="sm"
                        aria-label="Fit to viewport"
                        onClick={fitBpmnPreview}
                        disabled={!bpmnPreviewReady}
                      >
                        Fit to viewport
                      </Button>
                      <Button
                        type="button"
                        size="sm"
                        aria-label="Zoom in"
                        onClick={() => zoomBpmnPreview(1)}
                        disabled={!bpmnPreviewReady}
                      >
                        Zoom in
                      </Button>
                    </div>
                    <p
                      className="bpmn-preview-hint"
                      id="bpmn-preview-instructions"
                    >
                      Focus an element with findings and press Enter or Space,
                      or click or tap it to view its results. Drag the diagram
                      to pan or scroll within it to move. Hold Ctrl or Command
                      while scrolling to zoom.
                    </p>
                  </div>
                  <div
                    ref={bpmnPreviewRef}
                    id="bpmnDiagram"
                    className="diagram-container bpmn-preview-canvas"
                    role="region"
                    aria-label="BPMN diagram preview"
                    aria-describedby="bpmn-preview-instructions"
                  />
                </div>
              )}
              {previewType === "dmn" &&
                (previewDmnError ? (
                  <Alert
                    variant="destructive"
                    title="DMN preview unavailable"
                    description={previewDmnError}
                  />
                ) : (
                  <PreviewErrorBoundary
                    key={`dmn-${previewFileIndex}`}
                    previewName="DMN"
                    fallback={
                      <Alert
                        variant="destructive"
                        title="DMN preview unavailable"
                        description="The DMN preview could not be loaded. Reload the page to try again."
                      />
                    }
                  >
                    <Suspense
                      fallback={
                        <p className="preview-loading" role="status">
                          Loading preview…
                        </p>
                      }
                    >
                      <DmnPreview
                        xml={previewModelXml}
                        onError={setPreviewDmnError}
                      />
                    </Suspense>
                  </PreviewErrorBoundary>
                ))}
              {(previewType === "other" ||
                (previewType === "bpmn" && previewDiagramError)) && (
                <p
                  style={{
                    color: "var(--neutral-foreground-subtle)",
                    marginTop: "1rem",
                  }}
                >
                  {previewDiagramError
                    ? "The diagram could not be rendered. The findings for this file are listed below."
                    : "Diagram preview is only available for BPMN or DMN files. The findings for this file are listed below."}
                </p>
              )}
              {currentPreviewResult?.checkResponseJson != null && (
                <FindingsSection
                  header={previewTableHeader}
                  rows={previewTableRows}
                  onSelectElement={
                    previewType === "bpmn" && !previewDiagramError
                      ? selectFindingElement
                      : undefined
                  }
                  selectedElementId={selectedFindingElementId}
                  scrollRequest={findingScrollRequest}
                  focusRequest={findingFocusRequest}
                  hiddenSeverities={hiddenSeverities}
                  onHiddenSeveritiesChange={setHiddenSeverities}
                />
              )}
            </>
          )}
          {previewType === "form" && (
            <>
              {previewFormError ? (
                <Alert
                  variant="destructive"
                  title="Form preview unavailable"
                  description={previewFormError}
                />
              ) : (
                <PreviewErrorBoundary
                  key={`form-${previewFileIndex}`}
                  previewName="Form"
                  fallback={
                    <Alert
                      variant="destructive"
                      title="Form preview unavailable"
                      description="The form preview could not be loaded. Reload the page to try again."
                    />
                  }
                >
                  <Suspense
                    fallback={
                      <p className="preview-loading" role="status">
                        Loading preview…
                      </p>
                    }
                  >
                    <FormPreview
                      schema={previewFormSchema}
                      onError={setPreviewFormError}
                    />
                  </Suspense>
                </PreviewErrorBoundary>
              )}
              {currentPreviewResult?.checkResponseJson != null && (
                <FindingsSection
                  header={previewTableHeader}
                  rows={previewTableRows}
                  hiddenSeverities={hiddenSeverities}
                  onHiddenSeveritiesChange={setHiddenSeverities}
                />
              )}
            </>
          )}
        </>
      )}

    </div>
  </div>
)}

    </div>


  );

}

export default App;
