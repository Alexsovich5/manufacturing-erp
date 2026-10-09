*----------------------------------------------------------------------*
* Program: Z_PRODUCTION_REPORT
* Description: Custom production reporting for manufacturing KPIs
*
* Reference source only: this report has never been executed and its
* syntax has not been checked on an SAP system. Its logic is ported to
* src/main/java/com/example/erp/report/ProductionReport.java, which is
* covered by ProductionReportTest.
*----------------------------------------------------------------------*

REPORT Z_PRODUCTION_REPORT.

TABLES: AUFK, AFKO.

DATA: BEGIN OF gt_production OCCURS 0,
        aufnr TYPE aufnr,          " Production Order
        matnr TYPE matnr,          " Material Number
        gamng TYPE gamng,          " Order Quantity
        igmng TYPE igmng,          " Confirmed Yield
        gstrp TYPE co_gstrp,       " Scheduled Start
        gltrp TYPE co_gltrp,       " Scheduled Finish
      END OF gt_production.

DATA: gv_plant TYPE werks_d,
      gv_date_from TYPE sy-datum,
      gv_date_to TYPE sy-datum.

SELECTION-SCREEN BEGIN OF BLOCK b1 WITH FRAME TITLE text-001.
  SELECT-OPTIONS: s_plant FOR gv_plant OBLIGATORY,
                  s_date  FOR gv_date_from OBLIGATORY.
SELECTION-SCREEN END OF BLOCK b1.

START-OF-SELECTION.

  SELECT aufk~aufnr afko~plnbez AS matnr afko~gamng afko~igmng
         afko~gstrp afko~gltrp
    INTO CORRESPONDING FIELDS OF TABLE gt_production
    FROM aufk
    INNER JOIN afko ON aufk~aufnr = afko~aufnr
    WHERE aufk~werks IN s_plant
      AND afko~gstrp IN s_date.

  IF sy-subrc <> 0.
    MESSAGE 'No production orders found' TYPE 'I'.
    EXIT.
  ENDIF.

  PERFORM display_report.

*----------------------------------------------------------------------*
FORM display_report.
  DATA: lv_total_orders TYPE i,
        lv_completed TYPE i,
        lv_efficiency TYPE p DECIMALS 2.

  DESCRIBE TABLE gt_production LINES lv_total_orders.

  LOOP AT gt_production.
    IF gt_production-igmng > 0.
      lv_completed = lv_completed + 1.
    ENDIF.
  ENDLOOP.

  IF lv_total_orders > 0.
    lv_efficiency = ( lv_completed / lv_total_orders ) * 100.
  ENDIF.

  WRITE: / 'Production Report'.
  WRITE: / '=========================================='.
  ULINE.
  WRITE: / 'Total Orders:', lv_total_orders.
  WRITE: / 'Completed:', lv_completed.
  WRITE: / 'Efficiency:', lv_efficiency, '%'.
  ULINE.

  WRITE: / 'Order', 20 'Material', 40 'Quantity', 55 'Yield', 70 'Start', 85 'Finish'.
  ULINE.

  LOOP AT gt_production.
    WRITE: / gt_production-aufnr,
             20 gt_production-matnr,
             40 gt_production-gamng,
             55 gt_production-igmng,
             70 gt_production-gstrp,
             85 gt_production-gltrp.
  ENDLOOP.

ENDFORM.
