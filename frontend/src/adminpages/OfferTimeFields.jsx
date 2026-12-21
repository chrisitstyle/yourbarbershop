import { useTranslation } from "react-i18next";

export default function OfferTimeFields({ duration, buffer, setDuration, setBuffer, disabled }) {
  const { t } = useTranslation();
  return (
    <fieldset className="row g-2 mb-3" disabled={disabled}>
      <div className="col-sm-6">
        <label className="form-label" htmlFor="offer-duration">{t("common.durationMinutes")}</label>
        <input id="offer-duration" className="form-control" type="number" required
          min="5" max="180" step="5" value={duration}
          onChange={(event) => setDuration(event.target.value)} />
      </div>
      <div className="col-sm-6">
        <label className="form-label" htmlFor="offer-buffer">{t("common.bufferMinutes")}</label>
        <input id="offer-buffer" className="form-control" type="number" required
          min="0" max="30" step="5" value={buffer}
          onChange={(event) => setBuffer(event.target.value)} />
      </div>
      <output className="col-12" htmlFor="offer-duration offer-buffer">
        {t("common.totalMinutes")} {duration === "" || buffer === "" ? "—" : Number(duration) + Number(buffer)}
      </output>
    </fieldset>
  );
}
