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
  ProgressIndicator,
  ProgressStep,
  Button,
  Form,
  FormGroup,
  Checkbox,
  TextInput,
} from "@carbon/react";

import { Download, Launch, Close, Settings } from "@carbon/react/icons";
import DropZone from "./DropZone";
import FileItem from "./FileItem";
import FileResultsTable from "./FileResultsTable";
import {
  FINDINGS_TABLE_HEADER,
  SEVERITY_ORDER,
  buildFindingsRows,
  getHighestSeverity,
  getSeverityStyleKey,
  summarizeFindings,
} from "./findings";
import FindingsSection from "./FindingsSection";
import { parseFormSchema } from "./formSchema";
import { getPreviewType } from "./modelType";
import requestReviewBpmn from "./examples/request-review.bpmn?raw";
import {
  DEFAULT_PLATFORM_VERSION,
  getPlatformVersionAriaLabel,
  SUPPORTED_PLATFORM_VERSIONS,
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
// sync if that value ever changes). createFormData() appends
// FIXED_FORM_FIELD_COUNT non-file fields by default (platformVersion + the 6
// config options); filename preservation adds a part only when enabled.
const MAX_MULTIPART_PARTS = 100;
const FIXED_FORM_FIELD_COUNT = 7;
const MAX_BATCH_FILES = MAX_MULTIPART_PARTS - FIXED_FORM_FIELD_COUNT;

const LOCAL_CONVERTER_DOCS_URL =
  "https://docs.camunda.io/docs/guides/migrating-from-camunda-7/migration-tooling/diagram-converter/#local-web-application";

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

function App() {
  const baseUrl = ""; // Change this to "http://localhost:8080" if you want to play with it locally by using npm run dev

  const [step, setStep] = useState(0);
  const [files, setFiles] = useState([]);
  const [fileResults, setFileResults] = useState([]);
  const [validFiles, setValidFiles] = useState([]);
  const isSaaS = window.location.hostname !== "localhost";
  const [platformVersion, setPlatformVersion] = useState(DEFAULT_PLATFORM_VERSION);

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

  const [previewTableHeader, setPreviewTableHeader] = useState([]);
  const [previewTableRows, setPreviewTableRows] = useState([]);
  const [hiddenSeverities, setHiddenSeverities] = useState(() => new Set());

  const [showConfig, setShowConfig] = useState(false);
  const findingSummaryRef = useRef(null);
  const versionSegmentedRef = useRef(null);
  const bpmnPreviewRef = useRef(null);
  const bpmnViewerRef = useRef(null);
  const selectedFindingElementIdRef = useRef(null);
  const selectedMarkerElementIdRef = useRef(null);
  const previewDialogRef = useRef(null);
  const previewRequestIdRef = useRef(0);
  const previewedResultRef = useRef(null);
  const addFilesHeadingRef = useRef(null);
  const focusAddFilesAfterResetRef = useRef(false);
  // Ignore asynchronous responses from batches that the user has replaced.
  const batchGenerationRef = useRef(0);

  const closePreview = useCallback(() => {
    previewRequestIdRef.current += 1;
    setPreviewLoading(false);
    setBpmnPreviewReady(false);
    setIsPreviewOpen(false);
  }, [setBpmnPreviewReady, setIsPreviewOpen, setPreviewLoading]);

  useLayoutEffect(() => {
    if (step !== 0 || !focusAddFilesAfterResetRef.current) return;
    focusAddFilesAfterResetRef.current = false;
    addFilesHeadingRef.current?.focus();
  }, [step]);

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
  const allDone =
    fileResults.length > 0 &&
    fileResults.every((result) => result.status !== "uploading");
  const fileFindingEntries = files.map((file, index) => {
    const result = fileResults[index] || {};
    const findingRows = buildFindingsRows(result.checkResponseJson);
    return {
      file,
      index,
      result,
      findingRows,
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

    const leftPriority =
      left.highestSeverity === null
        ? SEVERITY_ORDER.length
        : SEVERITY_ORDER.indexOf(left.highestSeverity);
    const rightPriority =
      right.highestSeverity === null
        ? SEVERITY_ORDER.length
        : SEVERITY_ORDER.indexOf(right.highestSeverity);
    return leftPriority - rightPriority || left.index - right.index;
  });
  const displayedFileEntries = allDone ? filesByPriority : fileFindingEntries;
  const batchFindings = allDone
    ? fileFindingEntries.flatMap((entry) => entry.findingRows)
    : [];
  const batchSummary = summarizeFindings(batchFindings);
  const totalFindings = batchSummary.total;

  const [configOptions, setConfigOptions] = useState({
    defaultJobType: "camunda-7-job",
    keepJobTypeBlank: false,
    alwaysUseDefaultJobType: false,
    addDataMigrationExecutionListener: false,
    dataMigrationExecutionListenerJobType: "=if legacyId != null then \"migrator\" else \"noop\"",
    appendDocumentationOnlyTaskAndWarning: false,
    preserveOriginalFilename: false,
  });

  const batchFileLimit =
    MAX_BATCH_FILES - (configOptions.preserveOriginalFilename ? 1 : 0);
  // Warn before the hard limit so users can trim the batch or switch to the local converter.
  const batchFileWarningThreshold = Math.round(batchFileLimit * 0.9);

  function handleVersionKeyDown(event) {
    const navigationalKeys = [
      "ArrowRight",
      "ArrowDown",
      "ArrowLeft",
      "ArrowUp",
      "Home",
      "End",
    ];
    if (!navigationalKeys.includes(event.key)) return;

    event.preventDefault();
    const currentIndex = SUPPORTED_PLATFORM_VERSIONS.findIndex(
      (version) => version.value === platformVersion
    );
    let nextIndex = currentIndex;
    if (event.key === "ArrowRight" || event.key === "ArrowDown") {
      nextIndex = (currentIndex + 1) % SUPPORTED_PLATFORM_VERSIONS.length;
    } else if (event.key === "ArrowLeft" || event.key === "ArrowUp") {
      nextIndex =
        (currentIndex - 1 + SUPPORTED_PLATFORM_VERSIONS.length) %
        SUPPORTED_PLATFORM_VERSIONS.length;
    } else if (event.key === "Home") {
      nextIndex = 0;
    } else if (event.key === "End") {
      nextIndex = SUPPORTED_PLATFORM_VERSIONS.length - 1;
    }

    setPlatformVersion(SUPPORTED_PLATFORM_VERSIONS[nextIndex].value);
    versionSegmentedRef.current?.querySelectorAll("button")[nextIndex]?.focus();
  }

  useEffect(() => {
    if (
      !isPreviewOpen ||
      previewType !== "bpmn" ||
      previewDiagramError ||
      !previewModelXml
    ) {
      return;
    }
    let isActive = true;
    let viewer;
    let eventBus;
    let handleSelectionChanged;

    import("bpmn-js/lib/NavigatedViewer")
      .then(({ default: BpmnJS }) => {
        if (!isActive) return;

        viewer = new BpmnJS({ container: bpmnPreviewRef.current });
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
  ]);

  function selectFindingElement(elementId) {
    if (!elementId || elementId === '-') return;
    const viewer = bpmnViewerRef.current;
    if (!viewer) return;

    try {
      const element = viewer.get('elementRegistry').get(elementId);
      if (!element) return;

      const canvas = viewer.get('canvas');
      if (selectedMarkerElementIdRef.current &&
        selectedMarkerElementIdRef.current !== elementId) {
        canvas.removeMarker(selectedMarkerElementIdRef.current, 'finding-selected');
      }
      canvas.addMarker(elementId, 'finding-selected');
      selectedMarkerElementIdRef.current = elementId;
      canvas.scrollToElement(element);
      viewer.get('selection').select(element);
      selectedFindingElementIdRef.current = elementId;
      setSelectedFindingElementId(elementId);
    } catch (error) {
      console.error("Unable to locate finding element in the diagram:", error);
    }
  }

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

  useLayoutEffect(() => {
    if (!isPreviewOpen) return undefined;

    const dialogEl = previewDialogRef.current;
    const opener = document.activeElement;
    const previousBodyOverflow = document.body.style.overflow;
    document.body.style.overflow = 'hidden';
    const focusableSelector =
      'a[href], button:not([disabled]), input:not([disabled]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])';
    const getFocusable = () =>
      dialogEl ? Array.from(dialogEl.querySelectorAll(focusableSelector)) : [];

    (getFocusable()[0] || dialogEl)?.focus();

    function handleKeyDown(e) {
      if (e.key === 'Escape') {
        e.stopPropagation();
        closePreview();
        return;
      }
      if (e.key !== 'Tab' || !dialogEl) return;
      const items = getFocusable();
      if (items.length === 0) {
        e.preventDefault();
        dialogEl.focus();
        return;
      }
      const first = items[0];
      const last = items[items.length - 1];
      const active = document.activeElement;
      if (e.shiftKey && (active === first || !dialogEl.contains(active))) {
        e.preventDefault();
        last.focus();
      } else if (!e.shiftKey && (active === last || !dialogEl.contains(active))) {
        e.preventDefault();
        first.focus();
      }
    }

    document.addEventListener('keydown', handleKeyDown, true);
    return () => {
      document.removeEventListener('keydown', handleKeyDown, true);
      document.body.style.overflow = previousBodyOverflow;
      if (opener instanceof HTMLElement && document.contains(opener)) opener.focus();
    };
  }, [closePreview, isPreviewOpen]);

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

    // Send the selected target version on every request that uses this form data.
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
    const isCurrentBatch = () =>
      batchGenerationRef.current === batchGeneration;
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
    setStep(0);
  }

  async function responseErrorMessage(response, fallback) {
    const message = (await response.text()).trim();
    if (!message) return fallback;

    const contentType = response.headers.get("Content-Type") || "";
    if (!contentType.includes("application/json")) return message;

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
      return message;
    }
  }

  async function downloadXLS(filesToDownload = validFiles) {
    const formData = createFormData(filesToDownload);
    await download1("analysis.xlsx",
      await fetch(baseUrl + "/check", {
        body: formData,
        method: "POST",
        headers: {
          Accept:
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        },
      })
    );
  }
  async function downloadCSV() {
    const formData = createFormData(validFiles);
    //validFiles.forEach((file) => formData.append("file", file));
    await download1("analysis.csv",
      await fetch(baseUrl + "/check", {
        body: formData,
        method: "POST",
        headers: {
          Accept: "text/csv",
        },
      })
    );
  }
  async function downloadJSON() {
    const formData = createFormData(validFiles);
    await download1("analysis-results.json",
      await fetch(baseUrl + "/check", {
        body: formData,
        method: "POST",
        headers: {
          Accept: "application/vnd.camunda.analysis+json",
        },
      })
    );
  }
  async function downloadZIP() {
    const formData = createFormData(validFiles);
    //validFiles.forEach((file) => formData.append("file", file));
    await download1("converted-models.zip",
      await fetch(baseUrl + "/convertBatch", {
        body: formData,
        method: "POST",
      })
    );
  }

  const previewFileAt = useCallback(async (index, preserveSelection = false) => {
    const file = files[index];
    const response = fileResults[index];
    if (!file || !response) return;

    const requestId = ++previewRequestIdRef.current;
    setBpmnPreviewReady(false);
    previewedResultRef.current = response;
    const modelType = getPreviewType(file.name);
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
      <div className="whiteBox">
        <div>
          <div>
            <h1>Camunda Migration Analyzer &amp; Diagram Converter</h1>
            <p>
              Convert BPMN, DMN, and Camunda Form files to Camunda 8 and see what needs attention.
            </p>
            <p>
              <a href="https://docs.camunda.io/docs/guides/migrating-from-camunda-7/migration-tooling/diagram-converter/"
                rel="noopener noreferrer" target="_blank">
                Documentation
              </a>
            </p>
            {!isSaaS && (
              <div>
                <p>
                  <a href="https://diagram-converter.camunda.io">
                    Open online version
                  </a>
                </p>
              </div>
            )}
            {isSaaS && (
              <div>
                <p>
                  <a href="https://github.com/camunda/camunda-7-to-8-migration-tooling/releases">
                    Download local version
                  </a>
                </p>
                <p>
                  <a href="https://legal.camunda.com/licensing-and-other-legal-terms#trial-and-free">
                    Legal &amp; privacy
                  </a>
                </p>
              </div>
            )}
          </div>
        </div>
      </div>
      <div className="whiteBox centered">
        <div className="progressindicators">
          <ProgressIndicator spaceEqually>
            <ProgressStep
              current={step < 2}
              complete={step > 1}
              label="Configure"
            />
            <ProgressStep
              current={step === 2}
              complete={step > 2}
              label="Results"
            />
          </ProgressIndicator>
        </div>


        {step === 0 && (
          <>
            <section>
              <h2 ref={addFilesHeadingRef} tabIndex={-1}>
                Add files
              </h2>
              <p>
                Upload BPMN, DMN, or Camunda Form files to analyze and convert.
              </p>
              <p className="uploadGuidance">
                Batch actions (ZIP download, XLSX/CSV/JSON reports) support up to {batchFileLimit} files.
                Files are processed by Camunda&apos;s hosted service. To convert more files or keep
                sensitive models private,{" "}
                <a href={LOCAL_CONVERTER_DOCS_URL} target="_blank" rel="noopener noreferrer">
                  run the converter locally
                </a>.
              </p>
            </section>
            <div className="fileUploadBox">
              <DropZone
                onFiles={(files) => {
                  setFiles((prevFiles) => [...prevFiles, ...files]);
                }}
              />
              {files.length >= batchFileWarningThreshold && (
                <div className="uploadLimitNotice" role="alert">
                  <strong>
                    {files.length > batchFileLimit
                      ? `Batch limit exceeded (${batchFileLimit} max, ${files.length} added)`
                      : files.length === batchFileLimit
                      ? `Batch limit reached (${batchFileLimit} files)`
                      : `Approaching the batch limit (${files.length} of ${batchFileLimit} files)`}
                  </strong>
                  <p>
                    Combined ZIP and analysis-report downloads support up to{" "}
                    {batchFileLimit} files. Remove some files, or{" "}
                    <a href={LOCAL_CONVERTER_DOCS_URL} target="_blank" rel="noopener noreferrer">
                      run the diagram converter locally
                    </a>{" "}
                    to convert this batch.
                  </p>
                </div>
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
              {files.length === 0 && (
                <div className="mt-4 flex flex-wrap items-center gap-2">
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
                </div>
              )}
            </div>
            <section className="versionSelector">
              <h2>Target version</h2>
              <p>
                Choose the Camunda 8 version to convert to. Defaults to the
                latest stable version (8.9).
              </p>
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
                    <span className="versionSegmentHint">{version.hint}</span>
                  </button>
                ))}
              </div>
            </section>
            <Form className="configBox" onSubmit={(e) => e.preventDefault()}>
              <FormGroup legendText="Output filenames">
                <Checkbox
                  id="preserveOriginalFilename"
                  labelText="Use the uploaded file names"
                  checked={configOptions.preserveOriginalFilename}
                  aria-describedby="preserveOriginalFilenameHint"
                  onChange={(e, { checked }) =>
                    setConfigOptions((prev) => ({
                      ...prev,
                      preserveOriginalFilename: checked,
                    }))
                  }
                />
                <p id="preserveOriginalFilenameHint" className="configOptionHint">
                  {configOptions.preserveOriginalFilename
                    ? "Individual downloads and ZIP entries use the uploaded file name, for example order.bpmn."
                    : "Individual downloads and ZIP entries use a prefixed name, for example converted-c8-order.bpmn."}
                </p>
              </FormGroup>
            </Form>
            <p>
              Click the button below to analyze and convert your files.
            </p>

            <Form className="configBox" onSubmit={(e) => e.preventDefault()}>
              <h2>
                <Settings style={{ marginRight: '0.5rem' }} />
                Advanced options
                <Button
                  kind="ghost"
                  size="sm"
                  onClick={() => setShowConfig((prev) => !prev)}
                  className="withMarginBottom"
                >
                  {showConfig ? 'Hide' : 'Show'}
                </Button>
              </h2>
            {showConfig && (
                <FormGroup legendText="">
                  <Checkbox
                    id="appendDocumentationOnlyTaskAndWarning"
                    labelText="Append WARNING and TASK findings to BPMN documentation"
                    checked={configOptions.appendDocumentationOnlyTaskAndWarning}
                    aria-describedby="appendDocumentationOnlyTaskAndWarningHint"
                    onChange={(e, { checked }) =>
                      setConfigOptions((prev) => ({
                        ...prev,
                        appendDocumentationOnlyTaskAndWarning: checked,
                      }))
                    }
                  />
                  <p
                    id="appendDocumentationOnlyTaskAndWarningHint"
                    className="configOptionHint"
                  >
                    Appends findings with WARNING or TASK severity to the documentation of each
                    BPMN element, so you can act on them in the Modeler.
                    REVIEW and INFO messages are left out.
                  </p>
                  <div className="form-spacer" />
                  <Checkbox
                    id="addDataMigrationExecutionListener"
                    labelText="Add data migration execution listener"
                    checked={configOptions.addDataMigrationExecutionListener}
                    aria-describedby="addDataMigrationExecutionListenerHint"
                    onChange={(e, { checked }) =>
                      setConfigOptions((prev) => ({
                        ...prev,
                        addDataMigrationExecutionListener: checked,
                      }))
                    }
                  />
                  <p id="addDataMigrationExecutionListenerHint" className="configOptionHint">
                    Adds an execution listener to blank start events so the Camunda 7 Data
                    Migrator can track migrated instances.
                  </p>
                  <TextInput
                    id="dataMigrationExecutionListenerJobType"
                    labelText="Execution listener job type"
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
                  <div className="form-spacer" />
                  <Checkbox
                    id="keepJobTypeBlank"
                    labelText="Keep job type blank"
                    checked={configOptions.keepJobTypeBlank}
                    aria-describedby="keepJobTypeBlankHint"
                    onChange={(e, { checked }) =>
                      setConfigOptions((prev) => ({
                        ...prev,
                        keepJobTypeBlank: checked,
                      }))
                    }
                  />
                  <p id="keepJobTypeBlankHint" className="configOptionHint">
                    Leaves the job type empty on converted delegates so you can set it
                    yourself after conversion.
                  </p>
                  <div className="form-spacer" />
                  <Checkbox
                    id="defaultJobTypeEnabled"
                    labelText="Always use default job type"
                    checked={configOptions.defaultJobTypeEnabled}
                    aria-describedby="alwaysUseDefaultJobTypeHint"
                    disabled={configOptions.keepJobTypeBlank}
                    onChange={(e, { checked }) =>
                      setConfigOptions((prev) => ({
                        ...prev,
                        defaultJobTypeEnabled: checked,
                      }))
                    }
                  />
                  <p id="alwaysUseDefaultJobTypeHint" className="configOptionHint">
                    Fills every delegate's job type with the default value below, for
                    example to route all delegates to one job worker such as the Camunda 7
                    Adapter. Available when "Keep job type blank" is cleared.
                  </p>
                  <TextInput
                    id="defaultJobType"
                    labelText="Default job type"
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
                </FormGroup>
            )}
            </Form>




            <div className="analyzeButton">
              <Button
                kind="primary"
                size="lg"
                onClick={analyzeAndConvert}
                disabled={files.length === 0}
              >
                Analyze and convert
              </Button>
            </div>
          </>
        )}

        {step === 2 && (
          <>
            {/*
            <section>
              <Callout
                kind="success"
                title="Analysis and convertion complete"
                lowContrast
              />
            </section>
            */}

            <div className="resultsNav">
              <Button kind="secondary" size="sm" onClick={backToConfigure}>
                Back to configure
              </Button>
              <Button kind="secondary" size="sm" onClick={startNewBatch}>
                Start a new batch
              </Button>
            </div>
            <section>
              <h2 className="sectionHeading">Converted files</h2>
              <p>
                Download each converted file or all of them as a ZIP. Use the eye
                icon to preview analysis findings for each file; BPMN files also
                render a diagram, DMN files render a decision diagram, and forms
                show a form preview. Use Previous and Next to move through the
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
                    </div>
                    {totalFindings > 0 && (
                      <Button
                        kind="secondary"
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
                  ({ file, index, result: r, findingRows, highestSeverity }) => {
                    const modelType = getPreviewType(file.name);
                    const isForm = modelType === "form";
                    return {
                      id: `${file.name}-${index}`,
                      name: file.name,
                      status: r.status,
                      isChecked: r.checkResponseJson != null,
                      isConverted: r.convertedFileBlob != null,
                      findingCount: findingRows.length,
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
              <Button
                kind="tertiary"
                size="lg"
                renderIcon={Download}
                onClick={downloadZIP}
                disabled={validFiles.length === 0}
              >
                Download all as ZIP
              </Button>
            </section>
            <hr />

            <section>
              <h2 className="sectionHeading">Analysis results</h2>
              <p>Download the findings for all converted files:</p>
              <div className="download-options">
                <div className="download-row">
                  <Button
                    kind="primary"
                    size="md"
                    renderIcon={Download}
                    onClick={() => downloadXLS()}
                    disabled={validFiles.length === 0}
                  >
                    Download XLSX
                  </Button>
                  <p>
                    Excel workbook with all findings, ready to review and share.
                  </p>
                </div>
                <div className="download-row">
                  <Button
                    kind="primary"
                    size="md"
                    renderIcon={Download}
                    onClick={downloadCSV}
                    disabled={validFiles.length === 0}
                  >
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
                    migration tooling.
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
              <Button
                kind="tertiary"
                size="lg"
                renderIcon={Launch}
                href="https://docs.camunda.io/docs/guides/migrating-from-camunda-7/migration-journey/?utm_source=analyzer"
                target="_blank"
                rel="noopener noreferrer"
              >
                Open migration guide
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
            kind="secondary"
            size="sm"
            renderIcon={Close}
            onClick={closePreview}
          >
            Close
          </Button>
        </div>
      </div>

      <nav className="preview-navigation" aria-label="File preview navigation">
        <Button
          kind="secondary"
          size="sm"
          onClick={() => previewFileAt(previewFileIndex - 1)}
          disabled={previewFileIndex === 0}
        >
          Previous file
        </Button>
        <span className="preview-position" aria-live="polite" aria-atomic="true">
          {previewFileIndex + 1} of {files.length}
        </span>
        <Button
          kind="secondary"
          size="sm"
          onClick={() => previewFileAt(previewFileIndex + 1)}
          disabled={previewFileIndex === files.length - 1}
        >
          Next file
        </Button>
        <Button
          kind="secondary"
          size="sm"
          onClick={() => previewFileAt(nextFileWithFindingsIndex)}
          disabled={nextFileWithFindingsIndex === -1}
        >
          Next with findings
        </Button>
      </nav>

      {currentPreviewResult?.status === "error" && (
        <p className="form-preview-error" role="alert">
          {currentPreviewResult.errorMessage || "File processing failed."}
        </p>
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
          <p className="form-preview-error" role="alert">
            Analysis did not return findings for this file.
          </p>
        )}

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
                        kind="secondary"
                        size="sm"
                        aria-label="Zoom out"
                        onClick={() => zoomBpmnPreview(-1)}
                        disabled={!bpmnPreviewReady}
                      >
                        Zoom out
                      </Button>
                      <Button
                        type="button"
                        kind="secondary"
                        size="sm"
                        aria-label="Fit to viewport"
                        onClick={fitBpmnPreview}
                        disabled={!bpmnPreviewReady}
                      >
                        Fit to viewport
                      </Button>
                      <Button
                        type="button"
                        kind="secondary"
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
                      Drag the diagram to pan or scroll within it to move. Hold
                      Ctrl or Command while scrolling to zoom.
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
                  <p className="form-preview-error" role="alert">
                    DMN preview unavailable: {previewDmnError}
                  </p>
                ) : (
                  <PreviewErrorBoundary
                    key={`dmn-${previewFileIndex}`}
                    previewName="DMN"
                    fallback={
                      <p className="form-preview-error" role="alert">
                        <strong>DMN preview unavailable</strong>
                        <span>
                          The DMN preview could not be loaded. Reload the page
                          to try again.
                        </span>
                      </p>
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
                  hiddenSeverities={hiddenSeverities}
                  onHiddenSeveritiesChange={setHiddenSeverities}
                />
              )}
            </>
          )}
          {previewType === "form" && (
            <>
              {previewFormError ? (
                <p className="form-preview-error" role="alert">
                  {previewFormError}
                </p>
              ) : (
                <PreviewErrorBoundary
                  key={`form-${previewFileIndex}`}
                  previewName="Form"
                  fallback={
                    <p className="form-preview-error" role="alert">
                      <strong>Form preview unavailable</strong>
                      <span>
                        The form preview could not be loaded. Reload the page
                        to try again.
                      </span>
                    </p>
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