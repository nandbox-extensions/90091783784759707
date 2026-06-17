package com.nandbox.extension;

import com.nandbox.bots.api.Nandbox;
import com.nandbox.bots.api.NandboxClient;
import com.nandbox.bots.api.data.*;
import com.nandbox.bots.api.inmessages.*;
import com.nandbox.bots.api.outmessages.*;
import com.nandbox.bots.api.util.*;
import com.nandbox.bots.api.test.*;

import com.nandbox.extension.ExtensionAdapter;

import net.minidev.json.*;

import java.io.FileInputStream;
import java.io.IOException;
import java.util.Properties;
import java.text.DecimalFormat;

public class ExtensionCustomLogic extends ExtensionAdapter {
    private Nandbox.Api api;

    public static void main(String[] args) throws Exception {
        String TOKEN = "";
        Properties properties = new Properties();
        FileInputStream input = null;

        try {
            input = new FileInputStream("config.properties");
            properties.load(input);
            TOKEN = properties.getProperty("Token");
        } catch (IOException e) {
            e.printStackTrace();
        } finally {
            if (input != null) {
                try {
                    input.close();
                } catch (IOException e) {
                }
            }
        }

        NandboxClient client = NandboxClient.get();
        client.connect(TOKEN, new ExtensionCustomLogic());
    }

    @Override
    public void onConnect(Nandbox.Api api) {
        this.api = api;
    }

    @Override
    public void onReceive(JSONObject obj) {
        if (obj == null || api == null) {
            return;
        }

        Object method = obj.get("method");
        if (method == null || !(method instanceof String)) {
            return;
        }

        String m = (String) method;
        if (!"menu_callback".equals(m)) {
            return;
        }

        JSONObject payload = safeJSONObject(obj.get("payload"));
        if (payload == null) {
            return;
        }

        String callback = safeString(payload.get("callback"));
        if (callback.length() == 0) {
            return;
        }

        String chatId = safeString(payload.get("chat_id"));
        String userId = safeString(payload.get("user_id"));
        String appId = safeString(payload.get("app_id"));

        Integer chatSettings = safeInteger(payload.get("chat_settings"));

        if (userId.length() == 0 || appId.length() == 0) {
            return;
        }

        if ("reset".equals(callback)) {
            handleReset(userId, appId);
            return;
        }

        if ("calculate".equals(callback)) {
            handleCalculate(payload, chatId, userId, appId, chatSettings);
        }
    }

    private void handleReset(String userId, String appId) {
        JSONArray cells = new JSONArray();
        cells.add(makeTextFieldCell("equipmentCostCell", "equipmentCost", ""));
        cells.add(makeTextFieldCell("downPaymentCell", "downPayment", ""));
        cells.add(makeTextFieldCell("annualRateCell", "annualRate", ""));
        cells.add(makeTextFieldCell("termMonthsCell", "termMonths", ""));
        cells.add(makeTextFieldCell("monthlyPaymentCell", "monthlyPayment", ""));
        cells.add(makeTextFieldCell("residualValueCell", "residualValue", ""));

        cells.add(makeOutputCell("missingResultCell", "", ""));
        cells.add(makeOutputCell("totalInterestCell", "Total Interest Over Term", "$"));
        cells.add(makeOutputCell("averageInterestCell", "Average Interest per Month", "$"));
        cells.add(makeOutputCell("totalCostCell", "Total Cost of Ownership", "$"));

        String reference = Utils.getUniqueId();
        api.updateMenuCell(userId, "equipmentFinanceCalculator", appId, cells, reference, Boolean.FALSE);
    }

    private void handleCalculate(JSONObject payload, String chatId, String userId, String appId, Integer chatSettings) {
        FinanceInputs inputs = parseInputsFromPayload(payload);
        if (inputs == null) {
            sendTextIfPossible(chatId, userId, appId, chatSettings, "Unable to read inputs. Please try again.");
            return;
        }

        int missingCount = 0;
        String missingField = null;
        if (inputs.equipmentCost == null) {
            missingCount++;
            missingField = "equipmentCost";
        }
        if (inputs.downPayment == null) {
            missingCount++;
            missingField = "downPayment";
        }
        if (inputs.annualRate == null) {
            missingCount++;
            missingField = "annualRate";
        }
        if (inputs.termMonths == null) {
            missingCount++;
            missingField = "termMonths";
        }
        if (inputs.monthlyPayment == null) {
            missingCount++;
            missingField = "monthlyPayment";
        }
        if (inputs.residualValue == null) {
            missingCount++;
            missingField = "residualValue";
        }

        if (missingCount > 1) {
            applyErrorToMenu(userId, appId, "Error: Leave exactly one field empty to calculate.");
            sendTextIfPossible(chatId, userId, appId, chatSettings, "Error: More than one field is empty. Please leave exactly one field empty, then press Calculate.");
            return;
        }

        if (missingCount == 0) {
            applyErrorToMenu(userId, appId, "Please leave one field empty, then press Calculate.");
            sendTextIfPossible(chatId, userId, appId, chatSettings, "All fields are filled. Please clear exactly one field (the one you want to calculate) then press Calculate.");
            return;
        }

        FinanceResult result = computeMissing(inputs, missingField);
        if (result == null) {
            applyErrorToMenu(userId, appId, "Error: Cannot compute with these inputs.");
            sendTextIfPossible(chatId, userId, appId, chatSettings, "Error: Unable to compute the missing field. Please verify inputs.");
            return;
        }

        JSONArray cells = new JSONArray();
        cells.add(makeTextFieldCell("equipmentCostCell", "equipmentCost", formatMoney(result.equipmentCost.doubleValue())));
        cells.add(makeTextFieldCell("downPaymentCell", "downPayment", formatMoney(result.downPayment.doubleValue())));
        cells.add(makeTextFieldCell("annualRateCell", "annualRate", formatRate(result.annualRate.doubleValue())));
        cells.add(makeTextFieldCell("termMonthsCell", "termMonths", String.valueOf(result.termMonths.intValue())));
        cells.add(makeTextFieldCell("monthlyPaymentCell", "monthlyPayment", formatMoney(result.monthlyPayment.doubleValue())));
        cells.add(makeTextFieldCell("residualValueCell", "residualValue", formatMoney(result.residualValue.doubleValue())));

        cells.add(makeOutputCell("missingResultCell", "Calculated: " + result.calculatedFieldLabel, result.calculatedFieldValueText));
        cells.add(makeOutputCell("totalInterestCell", "Total Interest Over Term", "$" + formatMoney(result.totalInterest)));
        cells.add(makeOutputCell("averageInterestCell", "Average Interest per Month", "$" + formatMoney(result.avgInterestPerMonth)));
        cells.add(makeOutputCell("totalCostCell", "Total Cost of Ownership", "$" + formatMoney(result.totalCost)));

        String reference = Utils.getUniqueId();
        api.updateMenuCell(userId, "equipmentFinanceCalculator", appId, cells, reference, Boolean.FALSE);

        String summary = result.calculatedFieldLabel + ": " + result.calculatedFieldValueText + "\n" +
                "Total Interest: $" + formatMoney(result.totalInterest) + "\n" +
                "Avg Interest/Month: $" + formatMoney(result.avgInterestPerMonth) + "\n" +
                "Total Cost: $" + formatMoney(result.totalCost);
        sendTextIfPossible(chatId, userId, appId, chatSettings, summary);
    }

    private void applyErrorToMenu(String userId, String appId, String message) {
        JSONArray cells = new JSONArray();
        cells.add(makeOutputCell("missingResultCell", message, ""));
        cells.add(makeOutputCell("totalInterestCell", "Total Interest Over Term", "$"));
        cells.add(makeOutputCell("averageInterestCell", "Average Interest per Month", "$"));
        cells.add(makeOutputCell("totalCostCell", "Total Cost of Ownership", "$"));
        String reference = Utils.getUniqueId();
        api.updateMenuCell(userId, "equipmentFinanceCalculator", appId, cells, reference, Boolean.FALSE);
    }

    private FinanceInputs parseInputsFromPayload(JSONObject payload) {
        try {
            JSONArray dataArr = safeJSONArray(payload.get("data"));
            FinanceInputs inputs = new FinanceInputs();
            if (dataArr == null) {
                return inputs;
            }
            for (int i = 0; i < dataArr.size(); i++) {
                Object obj = dataArr.get(i);
                JSONObject jo = safeJSONObject(obj);
                if (jo == null) {
                    continue;
                }
                String id = safeString(jo.get("id"));
                String val = safeString(jo.get("value"));
                if (val.length() == 0) {
                    continue;
                }
                if ("equipmentCost".equals(id)) {
                    inputs.equipmentCost = new Double(parseDouble(val));
                } else if ("downPayment".equals(id)) {
                    inputs.downPayment = new Double(parseDouble(val));
                } else if ("annualRate".equals(id)) {
                    inputs.annualRate = new Double(parseDouble(val));
                } else if ("termMonths".equals(id)) {
                    inputs.termMonths = new Integer((int) Math.round(parseDouble(val)));
                } else if ("monthlyPayment".equals(id)) {
                    inputs.monthlyPayment = new Double(parseDouble(val));
                } else if ("residualValue".equals(id)) {
                    inputs.residualValue = new Double(parseDouble(val));
                }
            }
            if (inputs.termMonths != null && inputs.termMonths.intValue() <= 0) {
                inputs.termMonths = null;
            }
            return inputs;
        } catch (Exception e) {
            return null;
        }
    }

    private FinanceResult computeMissing(FinanceInputs in, String missingField) {
        if (in == null || missingField == null) {
            return null;
        }

        FinanceInputs x = new FinanceInputs(in);

        if (!validateKnownNonNegative(x, missingField)) {
            return null;
        }

        if ("annualRate".equals(missingField)) {
            return computeMissingAnnualRate(x);
        }

        if (x.annualRate == null) {
            return null;
        }

        double annualRate = x.annualRate.doubleValue();
        if (annualRate < 0) {
            return null;
        }

        if ("monthlyPayment".equals(missingField)) {
            if (x.equipmentCost == null || x.downPayment == null || x.termMonths == null || x.residualValue == null) {
                return null;
            }
            int n = x.termMonths.intValue();
            double cost = x.equipmentCost.doubleValue();
            double down = x.downPayment.doubleValue();
            double residual = x.residualValue.doubleValue();
            double pv = cost - down;
            if (pv < 0) {
                return null;
            }
            double r = (annualRate / 100.0) / 12.0;
            double pmt = paymentFromPVandFV(pv, residual, r, n);
            if (!isFinite(pmt) || pmt < 0) {
                return null;
            }
            x.monthlyPayment = new Double(pmt);
            return buildResult(x, missingField);
        }

        if ("equipmentCost".equals(missingField)) {
            if (x.downPayment == null || x.termMonths == null || x.monthlyPayment == null || x.residualValue == null) {
                return null;
            }
            int n = x.termMonths.intValue();
            double down = x.downPayment.doubleValue();
            double pmt = x.monthlyPayment.doubleValue();
            double residual = x.residualValue.doubleValue();
            double r = (annualRate / 100.0) / 12.0;
            double pv = presentValueFromPaymentAndFV(pmt, residual, r, n);
            if (!isFinite(pv) || pv < 0) {
                return null;
            }
            double cost = pv + down;
            if (!isFinite(cost) || cost < 0) {
                return null;
            }
            x.equipmentCost = new Double(cost);
            return buildResult(x, missingField);
        }

        if ("downPayment".equals(missingField)) {
            if (x.equipmentCost == null || x.termMonths == null || x.monthlyPayment == null || x.residualValue == null) {
                return null;
            }
            int n = x.termMonths.intValue();
            double cost = x.equipmentCost.doubleValue();
            double pmt = x.monthlyPayment.doubleValue();
            double residual = x.residualValue.doubleValue();
            double r = (annualRate / 100.0) / 12.0;
            double pv = presentValueFromPaymentAndFV(pmt, residual, r, n);
            if (!isFinite(pv) || pv < 0) {
                return null;
            }
            double down = cost - pv;
            if (!isFinite(down) || down < 0 || down > cost) {
                return null;
            }
            x.downPayment = new Double(down);
            return buildResult(x, missingField);
        }

        if ("residualValue".equals(missingField)) {
            if (x.equipmentCost == null || x.downPayment == null || x.termMonths == null || x.monthlyPayment == null) {
                return null;
            }
            int n = x.termMonths.intValue();
            double cost = x.equipmentCost.doubleValue();
            double down = x.downPayment.doubleValue();
            double pmt = x.monthlyPayment.doubleValue();
            double pv = cost - down;
            if (pv < 0) {
                return null;
            }
            double r = (annualRate / 100.0) / 12.0;
            double fv = futureValueFromPVandPayment(pv, pmt, r, n);
            if (!isFinite(fv) || fv < 0) {
                return null;
            }
            x.residualValue = new Double(fv);
            return buildResult(x, missingField);
        }

        if ("termMonths".equals(missingField)) {
            if (x.equipmentCost == null || x.downPayment == null || x.monthlyPayment == null || x.residualValue == null) {
                return null;
            }
            double cost = x.equipmentCost.doubleValue();
            double down = x.downPayment.doubleValue();
            double pv = cost - down;
            double pmt = x.monthlyPayment.doubleValue();
            double fv = x.residualValue.doubleValue();
            if (pv < 0 || pmt <= 0) {
                return null;
            }
            double r = (annualRate / 100.0) / 12.0;
            int n = solveTermMonths(pv, fv, r, pmt);
            if (n <= 0) {
                return null;
            }
            x.termMonths = new Integer(n);
            return buildResult(x, missingField);
        }

        return null;
    }

    private FinanceResult computeMissingAnnualRate(FinanceInputs x) {
        if (x == null) {
            return null;
        }
        if (x.equipmentCost == null || x.downPayment == null || x.termMonths == null || x.monthlyPayment == null || x.residualValue == null) {
            return null;
        }
        int n = x.termMonths.intValue();
        double cost = x.equipmentCost.doubleValue();
        double down = x.downPayment.doubleValue();
        double pv = cost - down;
        double pmt = x.monthlyPayment.doubleValue();
        double fv = x.residualValue.doubleValue();
        if (pv < 0 || pmt < 0 || fv < 0) {
            return null;
        }

        double rMonthly;
        if (Math.abs(pmt) < 1e-12) {
            if (Math.abs(pv - fv) < 1e-8) {
                rMonthly = 0.0;
            } else {
                return null;
            }
        } else {
            rMonthly = solveMonthlyRateBisection(pv, fv, n, pmt);
            if (rMonthly < 0) {
                return null;
            }
        }

        double annualRate = rMonthly * 12.0 * 100.0;
        if (!isFinite(annualRate) || annualRate < 0) {
            return null;
        }
        x.annualRate = new Double(annualRate);
        return buildResult(x, "annualRate");
    }

    private FinanceResult buildResult(FinanceInputs x, String missingField) {
        if (x.equipmentCost == null || x.downPayment == null || x.annualRate == null || x.termMonths == null || x.monthlyPayment == null || x.residualValue == null) {
            return null;
        }

        double cost = x.equipmentCost.doubleValue();
        double down = x.downPayment.doubleValue();
        int n = x.termMonths.intValue();
        double pmt = x.monthlyPayment.doubleValue();
        double residual = x.residualValue.doubleValue();

        if (cost < 0 || down < 0 || n <= 0 || pmt < 0 || residual < 0) {
            return null;
        }
        if (down > cost) {
            return null;
        }

        double totalPaid = down + (pmt * n) + residual;
        double totalInterest = totalPaid - cost;
        if (!isFinite(totalPaid) || !isFinite(totalInterest)) {
            return null;
        }

        FinanceResult r = new FinanceResult();
        r.equipmentCost = x.equipmentCost;
        r.downPayment = x.downPayment;
        r.annualRate = x.annualRate;
        r.termMonths = x.termMonths;
        r.monthlyPayment = x.monthlyPayment;
        r.residualValue = x.residualValue;

        r.totalInterest = totalInterest;
        r.avgInterestPerMonth = totalInterest / n;
        r.totalCost = totalPaid;

        r.calculatedFieldLabel = labelForField(missingField);
        r.calculatedFieldValueText = valueTextForField(missingField, x);

        return r;
    }

    private String valueTextForField(String field, FinanceInputs x) {
        if ("equipmentCost".equals(field)) {
            return "$" + formatMoney(x.equipmentCost.doubleValue());
        }
        if ("downPayment".equals(field)) {
            return "$" + formatMoney(x.downPayment.doubleValue());
        }
        if ("annualRate".equals(field)) {
            return formatRate(x.annualRate.doubleValue()) + "%";
        }
        if ("termMonths".equals(field)) {
            return String.valueOf(x.termMonths.intValue()) + " months";
        }
        if ("monthlyPayment".equals(field)) {
            return "$" + formatMoney(x.monthlyPayment.doubleValue());
        }
        if ("residualValue".equals(field)) {
            return "$" + formatMoney(x.residualValue.doubleValue());
        }
        return "";
    }

    private String labelForField(String field) {
        if ("equipmentCost".equals(field)) {
            return "Equipment Cost";
        }
        if ("downPayment".equals(field)) {
            return "Down Payment";
        }
        if ("annualRate".equals(field)) {
            return "Annual Interest Rate";
        }
        if ("termMonths".equals(field)) {
            return "Term in Months";
        }
        if ("monthlyPayment".equals(field)) {
            return "Monthly Payment";
        }
        if ("residualValue".equals(field)) {
            return "Residual Value";
        }
        return field;
    }

    private boolean validateKnownNonNegative(FinanceInputs x, String missingField) {
        if (x == null) {
            return false;
        }
        if (!"equipmentCost".equals(missingField) && x.equipmentCost != null && x.equipmentCost.doubleValue() < 0) {
            return false;
        }
        if (!"downPayment".equals(missingField) && x.downPayment != null && x.downPayment.doubleValue() < 0) {
            return false;
        }
        if (!"annualRate".equals(missingField) && x.annualRate != null && x.annualRate.doubleValue() < 0) {
            return false;
        }
        if (!"termMonths".equals(missingField) && x.termMonths != null && x.termMonths.intValue() <= 0) {
            return false;
        }
        if (!"monthlyPayment".equals(missingField) && x.monthlyPayment != null && x.monthlyPayment.doubleValue() < 0) {
            return false;
        }
        if (!"residualValue".equals(missingField) && x.residualValue != null && x.residualValue.doubleValue() < 0) {
            return false;
        }
        return true;
    }

    private double paymentFromPVandFV(double pv, double fv, double r, int n) {
        if (n <= 0) {
            return Double.NaN;
        }
        if (Math.abs(r) < 1e-12) {
            return (pv - fv) / n;
        }
        double pow = Math.pow(1.0 + r, n);
        double denom = 1.0 - (1.0 / pow);
        if (Math.abs(denom) < 1e-12) {
            return Double.NaN;
        }
        return (pv - (fv / pow)) * (r / denom);
    }

    private double presentValueFromPaymentAndFV(double pmt, double fv, double r, int n) {
        if (n <= 0) {
            return Double.NaN;
        }
        if (Math.abs(r) < 1e-12) {
            return (pmt * n) + fv;
        }
        double pow = Math.pow(1.0 + r, n);
        double pvPayments = pmt * (1.0 - (1.0 / pow)) / r;
        double pvFv = fv / pow;
        return pvPayments + pvFv;
    }

    private double futureValueFromPVandPayment(double pv, double pmt, double r, int n) {
        if (n <= 0) {
            return Double.NaN;
        }
        if (Math.abs(r) < 1e-12) {
            return pv - (pmt * n);
        }
        double pow = Math.pow(1.0 + r, n);
        double fv = pv * pow - pmt * (pow - 1.0) / r;
        return fv;
    }

    private int solveTermMonths(double pv, double fv, double r, double pmt) {
        if (pv < 0 || fv < 0 || pmt <= 0) {
            return -1;
        }
        if (Math.abs(r) < 1e-12) {
            double n = (pv - fv) / pmt;
            int ni = (int) Math.round(n);
            if (ni <= 0) {
                return -1;
            }
            return ni;
        }
        double numerator = pmt - r * fv;
        double denom = pmt - r * pv;
        if (numerator <= 0 || denom <= 0) {
            return -1;
        }
        double ratio = numerator / denom;
        if (ratio <= 0) {
            return -1;
        }
        double n = Math.log(ratio) / Math.log(1.0 + r);
        if (!isFinite(n) || n <= 0) {
            return -1;
        }
        int ni = (int) Math.round(n);
        if (ni <= 0) {
            return -1;
        }
        return ni;
    }

    private double solveMonthlyRateBisection(double pv, double fv, int n, double pmt) {
        double f0 = equationPV(pv, fv, n, pmt, 0.0);
        if (Math.abs(f0) < 1e-8) {
            return 0.0;
        }

        double low = 0.0;
        double high = 1.0;
        double fLow = f0;
        double fHigh = equationPV(pv, fv, n, pmt, high);

        int expand = 0;
        while (fLow * fHigh > 0 && expand < 60) {
            high = high * 2.0;
            if (high > 1000.0) {
                break;
            }
            fHigh = equationPV(pv, fv, n, pmt, high);
            expand++;
        }

        if (fLow * fHigh > 0) {
            return -1.0;
        }

        int iter = 0;
        while (iter < 120) {
            double mid = (low + high) / 2.0;
            double fMid = equationPV(pv, fv, n, pmt, mid);
            if (Math.abs(fMid) < 1e-10) {
                return mid;
            }
            if (fLow * fMid <= 0) {
                high = mid;
            } else {
                low = mid;
                fLow = fMid;
            }
            iter++;
        }
        return (low + high) / 2.0;
    }

    private double equationPV(double pv, double fv, int n, double pmt, double r) {
        double pvCalc = presentValueFromPaymentAndFV(pmt, fv, r, n);
        return pvCalc - pv;
    }

    private JSONObject makeTextFieldCell(String cellId, String valueId, String value) {
        JSONObject cell = new JSONObject();
        cell.put("cell_id", cellId);
        JSONArray v = new JSONArray();
        JSONObject one = new JSONObject();
        one.put("id", valueId);
        one.put("value", value);
        v.add(one);
        cell.put("value", v);
        return cell;
    }

    private JSONObject makeOutputCell(String cellId, String headline, String subhead) {
        JSONObject cell = new JSONObject();
        cell.put("cell_id", cellId);
        cell.put("headline", headline);
        cell.put("subhead", subhead);
        return cell;
    }

    private void sendTextIfPossible(String chatId, String userId, String appId, Integer chatSettings, String text) {
        if (chatId == null || chatId.length() == 0) {
            return;
        }
        sendText(chatId, userId, appId, chatSettings, text);
    }

    private void sendText(String chatId, String userId, String appId, Integer chatSettings, String text) {
        if (text == null) {
            text = "";
        }
        String reference = Utils.getUniqueId();
        api.sendText(chatId, text, reference, null, userId, new Integer(0), Boolean.FALSE, chatSettings, null, null, null, appId);
    }

    private String formatMoney(double v) {
        DecimalFormat df = new DecimalFormat("0.00");
        return df.format(v);
    }

    private String formatRate(double v) {
        DecimalFormat df = new DecimalFormat("0.####");
        return df.format(v);
    }

    private boolean isFinite(double v) {
        return !(Double.isNaN(v) || Double.isInfinite(v));
    }

    private double parseDouble(String s) {
        if (s == null) {
            return 0.0;
        }
        String t = s.trim();
        if (t.length() == 0) {
            return 0.0;
        }
        t = t.replace(",", "");
        if (t.startsWith("$")) {
            t = t.substring(1);
        }
        if (t.endsWith("%")) {
            t = t.substring(0, t.length() - 1);
        }
        return Double.parseDouble(t);
    }

    private String safeString(Object o) {
        if (o == null) {
            return "";
        }
        return String.valueOf(o);
    }

    private Integer safeInteger(Object o) {
        if (o == null) {
            return null;
        }
        if (o instanceof Integer) {
            return (Integer) o;
        }
        if (o instanceof Long) {
            return new Integer(((Long) o).intValue());
        }
        if (o instanceof Double) {
            return new Integer(((Double) o).intValue());
        }
        if (o instanceof Float) {
            return new Integer(((Float) o).intValue());
        }
        try {
            return new Integer(Integer.parseInt(String.valueOf(o)));
        } catch (Exception e) {
            return null;
        }
    }

    private JSONObject safeJSONObject(Object o) {
        if (o instanceof JSONObject) {
            return (JSONObject) o;
        }
        return null;
    }

    private JSONArray safeJSONArray(Object o) {
        if (o instanceof JSONArray) {
            return (JSONArray) o;
        }
        return null;
    }

    private static class FinanceInputs {
        Double equipmentCost;
        Double downPayment;
        Double annualRate;
        Integer termMonths;
        Double monthlyPayment;
        Double residualValue;

        FinanceInputs() {
        }

        FinanceInputs(FinanceInputs other) {
            if (other != null) {
                this.equipmentCost = other.equipmentCost;
                this.downPayment = other.downPayment;
                this.annualRate = other.annualRate;
                this.termMonths = other.termMonths;
                this.monthlyPayment = other.monthlyPayment;
                this.residualValue = other.residualValue;
            }
        }
    }

    private static class FinanceResult {
        Double equipmentCost;
        Double downPayment;
        Double annualRate;
        Integer termMonths;
        Double monthlyPayment;
        Double residualValue;

        String calculatedFieldLabel;
        String calculatedFieldValueText;

        double totalInterest;
        double avgInterestPerMonth;
        double totalCost;
    }
}
