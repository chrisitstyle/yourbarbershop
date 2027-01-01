import { useTranslation } from "react-i18next";
import FormInput from "../components/FormInput";
import { validateOfferField } from "../utils/offerValidation";
import {
  MAX_BUFFER_MINUTES,
  MAX_DURATION_MINUTES,
  MIN_BUFFER_MINUTES,
  MIN_DURATION_MINUTES,
  TIME_STEP_MINUTES,
} from "../utils/offerConstraints";

const timeFields = [
  { name: "durationMinutes", id: "offer-duration", min: MIN_DURATION_MINUTES, max: MAX_DURATION_MINUTES },
  { name: "bufferMinutes", id: "offer-buffer", min: MIN_BUFFER_MINUTES, max: MAX_BUFFER_MINUTES },
];

/** Show combined occupancy only when both inputs pass validation. */
export default function OfferTimeFields({ values, errors, onChange, onBlur, disabled }) {
  const { t } = useTranslation();
  const { durationMinutes, bufferMinutes } = values;
  const validTimes = timeFields.every(
    ({ name }) => !errors[name] && !validateOfferField(name, values[name]),
  );
  const total = validTimes ? Number(durationMinutes) + Number(bufferMinutes) : "—";

  return (
    <fieldset className="row g-2 mb-3" disabled={disabled}>
      {timeFields.map(({ name, id, min, max }) => (
        <div key={name} className="col-sm-6">
          <label className="form-label" htmlFor={id}>{t(`common.${name}`)}</label>
          <FormInput
            id={id}
            name={name}
            type="number"
            required
            min={min}
            max={max}
            step={TIME_STEP_MINUTES}
            value={values[name]}
            error={errors[name]}
            onChange={onChange}
            onBlur={onBlur}
          />
        </div>
      ))}
      <output className="col-12" htmlFor="offer-duration offer-buffer">
        {t("common.totalMinutes")} {total}
      </output>
    </fieldset>
  );
}
