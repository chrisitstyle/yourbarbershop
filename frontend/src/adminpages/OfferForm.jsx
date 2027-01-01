import { useState } from "react";
import { useTranslation } from "react-i18next";
import { toast } from "sonner";
import FormInput from "../components/FormInput";
import FieldError from "../components/FieldError";
import { DEFAULT_BUFFER_MINUTES, DEFAULT_DURATION_MINUTES } from "../utils/offerConstraints";
import { toOfferRequest, validateOfferField } from "../utils/offerValidation";
import OfferTimeFields from "./OfferTimeFields";

/** Keep editable values as strings so clearing a field never restores a default or produces zero. */
function getInitialOfferValues(offer) {
  return {
    kind: offer?.kind ?? "",
    cost: String(offer?.cost ?? ""),
    durationMinutes: String(offer ? offer.durationMinutes ?? "" : DEFAULT_DURATION_MINUTES),
    bufferMinutes: String(offer ? offer.bufferMinutes ?? "" : DEFAULT_BUFFER_MINUTES),
  };
}

/** Keep an editable draft until the parent switches to a different offer ID. */
export default function OfferForm({ offer, mutation, children }) {
  const { t } = useTranslation();
  const [values, setValues] = useState(() => getInitialOfferValues(offer));
  const [errors, setErrors] = useState({});
  const kindId = offer ? "kind" : "ao-kind";
  const costId = offer ? "cost" : "ao-cost";

  function validateInput({ target: { name, value } }) {
    setErrors((previous) => ({ ...previous, [name]: validateOfferField(name, value) }));
  }

  function handleBlur(event) {
    if (typeof errors[event.target.name] !== "string") {
      validateInput(event);
    }
  }

  function handleChange(event) {
    const { name, value } = event.target;
    setValues((previous) => ({ ...previous, [name]: value }));
    if (errors[name]) {
      validateInput(event);
    }
  }

  function handleSubmit(event) {
    event.preventDefault();
    if (mutation.isPending) {
      return;
    }

    const form = event.currentTarget;
    const fieldNames = Object.keys(values);
    const validationErrors = {};
    for (const name of fieldNames) {
      const error = validateOfferField(name, values[name]);
      if (error) {
        validationErrors[name] = error;
      }
    }

    setErrors(validationErrors);
    const firstInvalid = Object.keys(validationErrors)[0];
    if (firstInvalid) {
      form.elements.namedItem(firstInvalid).focus();
      return;
    }

    mutation.mutate(toOfferRequest(values), {
      onSuccess: () => {
        if (!offer) {
          setValues(getInitialOfferValues());
        }
      },
      onError: (error) => {
        const data = error.response?.data ?? error.data;
        const fieldErrors = {};
        for (const name of fieldNames) {
          if (typeof data?.[name] === "string" && data[name]) {
            fieldErrors[name] = data[name];
          }
        }

        if (Object.keys(fieldErrors).length) {
          setErrors(fieldErrors);
          return;
        }

        const message = typeof data === "string" ? data : data?.message ?? error.message;
        toast.error(message || t(offer ? "admin.messages.editError" : "admin.messages.addOfferError"));
      },
    });
  }

  return (
    <form noValidate onSubmit={handleSubmit}>
      <div className="mb-3">
        <label htmlFor={kindId} className="form-label">{t("admin.offers.kind")}</label>
        <FormInput
          id={kindId}
          name="kind"
          type="text"
          value={values.kind}
          error={errors.kind}
          onChange={handleChange}
          onBlur={handleBlur}
          placeholder={offer ? undefined : t("admin.offers.kindPlaceholder")}
          required
          disabled={mutation.isPending}
        />
      </div>

      <div className="mb-4">
        <label htmlFor={costId} className="form-label">{t("admin.offers.cost")}</label>
        <div className="input-group">
          <input
            id={costId}
            name="cost"
            type="text"
            inputMode="decimal"
            className={errors.cost ? "form-control is-invalid" : "form-control"}
            value={values.cost}
            onChange={handleChange}
            onBlur={handleBlur}
            aria-invalid={Boolean(errors.cost)}
            aria-describedby={errors.cost ? `${costId}-hint ${costId}-error` : `${costId}-hint`}
            placeholder={offer ? undefined : "0.00"}
            required
            disabled={mutation.isPending}
          />
          <span className="input-group-text">{t("common.currency")}</span>
        </div>
        <FieldError id={`${costId}-error`} error={errors.cost} />
        <div id={`${costId}-hint`} className="form-text">
          {t(offer ? "admin.offers.costHint" : "admin.offers.costHelp")}
        </div>
      </div>

      <OfferTimeFields
        values={values}
        errors={errors}
        onChange={handleChange}
        onBlur={handleBlur}
        disabled={mutation.isPending}
      />

      {children}
    </form>
  );
}
